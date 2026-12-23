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
import java.util.function.Function;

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
    private final PinnedVanillaRegistrySnapshot registry;
    private final LinkedHashMap<UUID,Member> members=new LinkedHashMap<>();
    private final java.util.IdentityHashMap<AuthenticatedPlayChat.MessageAccepted,Optional<Moderation>> commandRules=
            new java.util.IdentityHashMap<>();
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
        this.registry=Objects.requireNonNull(registry);
        chatId=registry.networkId("minecraft:chat_type","minecraft:chat").orElseThrow();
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
        /**
         * Validate a command on this verified lease. The owner executes CommandAccepted
         * with its live permissions, then calls commandProcessed after queuing the response.
         */
        AuthenticatedPlayChat.Decision routeCommand(byte[] body,int permission,
                Function<String,Set<String>> snapshotNames)throws IOException {
            checkOwner();
            if(members.get(id)!=this || !current.getAsBoolean())throw new ProtocolException("retired signed chat lease");
            commandRules.clear();
            long now=wallTime.getAsLong();
            var decision=chat.receive(body,now);
            if(decision instanceof AuthenticatedPlayChat.RequestRouting request)
                return chat.validateCommand(request,permission,snapshotNames,now);
            return decision;
        }
        AuthenticatedPlayChat.Decision validateRewrittenCommand(String command,int permission,
                Function<String,Set<String>> snapshotNames)throws IOException {
            checkOwner();
            if(members.get(id)!=this||!current.getAsBoolean())throw new ProtocolException("retired signed chat lease");
            return chat.validateRewrittenUnsigned(command,permission,snapshotNames,wallTime.getAsLong());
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

    /** Deliver one validated command message to an admitted recipient on the world owner. */
    void deliverCommand(UUID sender,AuthenticatedPlayChat.MessageAccepted message,UUID recipient,String chatType,
            Tag senderName,Optional<Tag> targetName,Optional<Tag> shown)throws IOException {
        checkOwner();
        var source=members.get(sender);
        var target=members.get(recipient);
        if(source==null||target==null||!source.current.getAsBoolean()||!target.current.getAsBoolean()
                ||!message.profile().id().equals(sender)||!message.trustedAt(wallTime.getAsLong()))return;
        if(source!=target&&!knowsTab.test(sender,recipient))return;
        var rule=commandRules.get(message);
        if(rule==null){
            rule=Objects.requireNonNull(policy.decide(message));
            commandRules.put(message,rule);
        }
        if(rule.isEmpty())return;
        var moderation=rule.orElseThrow();
        if(moderation.excluded().contains(recipient))return;
        var display=PlayChatPresentation.broadcast(source.preference(false),
                source==target?List.of():List.of(target.preference(false)),moderation.filter(),moderation.forceFilter());
        Optional<Mask> mask=source==target?display.echoMask():display.peers().stream().findFirst().map(PlayChatPresentation.Delivery::mask);
        if(mask.isPresent()){
            var type=new ChatType(registry.networkId("minecraft:chat_type",chatType).orElseThrow(
                    ()->new IllegalArgumentException("unknown chat type")),senderName,targetName);
            var packet=target.chat.deliver(message,type,shown,mask.orElseThrow());
            if(packet.isPresent()){
                var out=packet.orElseThrow();
                target.remote.publish(out.packet(),out.closeKey());
            }
        }
        if(display.notice().isPresent())source.remote.publish(display.notice().orElseThrow().encode(),Optional.empty());
    }

    static byte[] notice(String key)throws IOException{
        // Original JavaHashMap iteration emits these two stock component keys in this order.
        var component=new LinkedHashMap<String,Tag>(2);
        component.put("color",new StringTag("red"));
        component.put("translate",new StringTag(key));
        return new PlayChatPresentation.SystemMessage(new CompoundTag(component),false).encode();
    }
}
