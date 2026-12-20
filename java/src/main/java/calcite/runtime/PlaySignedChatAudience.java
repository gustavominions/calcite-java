package calcite.runtime;

import calcite.wire.AuthenticatedPlayChat;
import calcite.wire.ConfigurationPackets.ClientInformation;
import calcite.wire.LoginConfigurationSession.Result;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.Tag;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.PlayChatPackets.ChatType;
import calcite.wire.PlayChatPackets.Mask;
import calcite.wire.PlayChatPresentation;
import calcite.wire.PlayPlayerListPacket;
import calcite.wire.ProtocolException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiPredicate;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;
import java.util.function.Predicate;

/** Explicit moderated, signed-only ordinary chat for a bounded verified Play audience. */
public final class PlaySignedChatAudience {
    public record Moderation(Mask filter,boolean forceFilter,Set<UUID> excluded) {
        public Moderation{Objects.requireNonNull(filter);excluded=Set.copyOf(excluded);}
    }
    @FunctionalInterface public interface Policy {
        /** Return empty to withhold this message. Does not confer sender or recipient authority. */
        Optional<Moderation> decide(AuthenticatedPlayChat.MessageAccepted message)throws IOException;
    }
    @FunctionalInterface interface Remote {
        void publish(byte[] packet,Optional<String> terminal)throws IOException;
    }
    record Step(List<byte[]> packets,Optional<String> terminal) {
        Step{packets=List.copyOf(packets);}
        static Step empty(){return new Step(List.of(),Optional.empty());}
    }

    private final Set<UUID> permitted;
    private final int capacity,chatSeconds,commandSeconds;
    private final Predicate<UUID> operator;
    private final LongSupplier wallTime;
    private final Policy policy;
    private final BiPredicate<UUID,UUID> knowsTab;
    private final int chatId;
    private final LinkedHashMap<UUID,Member> members=new LinkedHashMap<>();
    private final AtomicReference<Thread> owner=new AtomicReference<>();

    /**
     * The owner defines an authorized membership set and which recipients know each subject's
     * existing tab entry. The predicate is (subject, recipient); this route never invents a tab
     * admission or sources time/keys from the network.
     */
    public PlaySignedChatAudience(PinnedVanillaRegistrySnapshot registry,Set<UUID> permitted,LongSupplier wallTime,
                                  BiPredicate<UUID,UUID> knowsTab,Policy policy){
        this(registry,Set.copyOf(permitted),permitted.size(),wallTime,knowsTab,policy,10,10,id->false);
    }

    /** Admit verified secure conversations up to the cohort's configured capacity. */
    public static PlaySignedChatAudience authenticatedCohort(PinnedVanillaRegistrySnapshot registry,int capacity,
            LongSupplier wallTime,BiPredicate<UUID,UUID> knowsTab,Policy policy,int chatSeconds,int commandSeconds,
            Predicate<UUID> operator) {
        return new PlaySignedChatAudience(registry,null,capacity,wallTime,knowsTab,policy,chatSeconds,commandSeconds,operator);
    }

    private PlaySignedChatAudience(PinnedVanillaRegistrySnapshot registry,Set<UUID> permitted,int capacity,LongSupplier wallTime,
            BiPredicate<UUID,UUID> knowsTab,Policy policy,int chatSeconds,int commandSeconds,Predicate<UUID> operator){
        chatId=Objects.requireNonNull(registry).networkId("minecraft:chat_type","minecraft:chat").orElseThrow();
        this.permitted=permitted;
        if(capacity<1||capacity>128)throw new IllegalArgumentException("invalid bounded signed chat membership");
        this.capacity=capacity;this.chatSeconds=chatSeconds;this.commandSeconds=commandSeconds;
        this.operator=Objects.requireNonNull(operator);
        this.wallTime=Objects.requireNonNull(wallTime);this.knowsTab=Objects.requireNonNull(knowsTab);this.policy=Objects.requireNonNull(policy);
    }

    Member join(Result verified,AuthenticatedPlayChat chat,BooleanSupplier current,Remote remote)throws ProtocolException{
        checkOwner();UUID id=verified.profile().id();
        if(!chat.boundToSecureConversation(verified)||(permitted!=null&&!permitted.contains(id))
                ||members.containsKey(id)||members.size()>=capacity)
            throw new ProtocolException("signed chat is not authorized for this verified lease");
        var member=new Member(id,chat,verified.clientInformation(),current,remote);
        members.put(id,member);
        return member;
    }

    private void checkOwner(){
        Thread here=Thread.currentThread();
        if(owner.get()!=here&&!owner.compareAndSet(null,here))throw new IllegalStateException("signed chat audience is coordinator-owned");
    }

    final class Member implements AutoCloseable {
        private final UUID id;
        private final AuthenticatedPlayChat chat;
        private final BooleanSupplier current;
        private final Remote remote;
        private final ChatSpamThrottler chatSpam=new ChatSpamThrottler(chatSeconds);
        private final ChatSpamThrottler commandSpam=new ChatSpamThrottler(commandSeconds);
        private final LinkedHashMap<UUID,PlayPlayerListPacket.Update> announced=new LinkedHashMap<>();
        private PlayPlayerListPacket.Update session;
        private ClientInformation options;

        Member(UUID id,AuthenticatedPlayChat chat,ClientInformation options,BooleanSupplier current,Remote remote){
            this.id=id;this.chat=chat;this.options=options;this.current=current;this.remote=remote;
        }
        void preferences(ClientInformation next){
            checkOwner();options=Objects.requireNonNull(next);chat.updateVisibility(next.chatVisibility());
        }
        void tick()throws IOException{
            checkOwner();chatSpam.tick();commandSpam.tick();
            // A peer can acquire its tab entry after the original session update arrived.
            for(var subject:members.values())if(subject!=this&&subject.session!=null&&current.getAsBoolean()
                    &&knowsTab.test(subject.id,id)&&announced.get(subject.id)!=subject.session){
                remote.publish(PlayPlayerListPacket.writeUpdate(subject.session),Optional.empty());
                announced.put(subject.id,subject.session);
            }
        }
        /** Called after the command's response has been queued. */
        boolean commandProcessed(){
            checkOwner();return commandSpam.recordMessage()||operator.test(id);
        }
        Step receive(byte[] body)throws IOException{
            checkOwner();
            if(members.get(id)!=this)throw new ProtocolException("retired signed chat lease");
            return switch(chat.receive(body,wallTime.getAsLong())){
                case AuthenticatedPlayChat.Ignored ignored -> Step.empty();
                case AuthenticatedPlayChat.RequestRouting command -> throw new ProtocolException("signed chat route does not accept commands");
                case AuthenticatedPlayChat.CommandAccepted command -> throw new ProtocolException("unexpected command result");
                case AuthenticatedPlayChat.Close close -> new Step(List.of(),Optional.of(close.translationKey()));
                case AuthenticatedPlayChat.Notice notice -> new Step(List.of(notice(notice.translationKey())),Optional.empty());
                case AuthenticatedPlayChat.SessionAnnouncement update -> announce(update.tabUpdate());
                case AuthenticatedPlayChat.MessageAccepted accepted -> {
                    var result=message(accepted);
                    if(result.terminal().isEmpty()&&!chatSpam.recordMessage()&&!operator.test(id))
                        yield new Step(result.packets(),Optional.of("disconnect.spam"));
                    yield result;
                }
            };
        }
        private Step announce(PlayPlayerListPacket.Update update)throws IOException{
            session=update;
            byte[] packet=PlayPlayerListPacket.writeUpdate(update);
            for(var peer:members.values())if(peer!=this&&peer.current.getAsBoolean()&&knowsTab.test(id,peer.id)){
                peer.remote.publish(packet,Optional.empty());
                peer.announced.put(id,update);
            }
            return new Step(List.of(packet),Optional.empty());
        }
        private Step message(AuthenticatedPlayChat.MessageAccepted from)throws IOException{
            if(!from.trustedAt(wallTime.getAsLong())||from.signature().isEmpty())return Step.empty();
            var decision=Objects.requireNonNull(policy.decide(from));
            if(decision.isEmpty())return Step.empty();
            var rule=decision.orElseThrow();
            var peers=members.values().stream().filter(p->p!=this&&p.current.getAsBoolean()).toList();
            var audience=peers.stream().map(p->p.preference(rule.excluded().contains(p.id)||!knowsTab.test(id,p.id))).toList();
            var display=PlayChatPresentation.broadcast(preference(rule.excluded().contains(id)),audience,rule.filter(),rule.forceFilter());
            var type=new ChatType(chatId,new StringTag(from.profile().name()),Optional.empty());
            for(var delivery:display.peers()){
                var peer=peers.get(delivery.offset());
                var packet=peer.chat.deliver(from,type,Optional.empty(),delivery.mask());
                if(packet.isPresent()){
                    var out=packet.orElseThrow();
                    peer.remote.publish(out.packet(),out.closeKey());
                }
            }
            var out=new ArrayList<byte[]>(2);
            Optional<String> end=Optional.empty();
            if(display.echoMask().isPresent()){
                var own=chat.deliver(from,type,Optional.empty(),display.echoMask().orElseThrow());
                if(own.isPresent()){
                    out.add(own.orElseThrow().packet());
                    end=own.orElseThrow().closeKey();
                }
            }
            if(display.notice().isPresent())out.add(display.notice().orElseThrow().encode());
            return new Step(out,end);
        }
        private PlayChatPresentation.Peer preference(boolean excluded){
            return new PlayChatPresentation.Peer(options.chatVisibility(),options.textFiltering(),excluded);
        }
        @Override public void close(){
            checkOwner();members.remove(id,this);
            for(var peer:members.values())peer.announced.remove(id);
        }
    }

    private static byte[] notice(String key)throws IOException{
        // Original JavaHashMap iteration emits these two stock component keys in this order.
        var component=new LinkedHashMap<String,Tag>(2);
        component.put("color",new StringTag("red"));
        component.put("translate",new StringTag(key));
        return new PlayChatPresentation.SystemMessage(new CompoundTag(component),false).encode();
    }
}
