package calcite.wire;

import calcite.command.CommandParser;
import java.io.IOException;
import java.security.PublicKey;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Function;

import static calcite.wire.PlayChatPackets.*;

/**
 * Owner-confined chat message and ACK adapter scoped to an authenticated Play handoff.
 * The world still owns filtering, recipients, spam, plugin events and command routing.
 */
public final class AuthenticatedPlayChat {
    private static final int CACHE_LIMIT = 128;
    private static final int CHAT = PlayPacketSupport.id(PacketRegistry.Direction.SERVERBOUND,"chat");
    private static final int ACK = PlayPacketSupport.id(PacketRegistry.Direction.SERVERBOUND,"chat_ack");
    private static final int SESSION = PlayPacketSupport.id(PacketRegistry.Direction.SERVERBOUND,"chat_session_update");
    private static final int COMMAND = PlayPacketSupport.id(PacketRegistry.Direction.SERVERBOUND,"chat_command");
    private static final int SIGNED_COMMAND = PlayPacketSupport.id(PacketRegistry.Direction.SERVERBOUND,"chat_command_signed");
    private static final String VALIDATION_FAILED = "multiplayer.disconnect.chat_validation_failed";
    private static final String TOO_MANY_PENDING = "multiplayer.disconnect.too_many_pending_chats";
    private final ThreadBroker owner = new ThreadBroker();
    private final BooleanSupplier withinPlay;
    private final LoginConfigurationSession.Result connection;
    private final LoginPackets.Profile profile;
    private final boolean secure, hasTrustedKeys;
    private final SignedChatValidation validator;
    private final SignedChatValidation.LastSeen lastSeen = new SignedChatValidation.LastSeen();
    private final ArrayList<Signature> cache = new ArrayList<>(CACHE_LIMIT);
    private ConfigurationPackets.ChatVisibility visibility;
    private int globalIndex;
    private boolean hasSession, terminated;

    // The transport constructs this after successful online authentication and
    // completion of the initial, verifier-bound Play sequence.
    AuthenticatedPlayChat(LoginConfigurationSession.Result result, boolean secure, List<PublicKey> serviceKeys,
                          BooleanSupplier withinPlay) {
        connection = result;
        profile = result.profile();
        visibility = result.clientInformation().chatVisibility();
        validator = new SignedChatValidation(profile.id(), serviceKeys);
        this.secure = secure;
        hasTrustedKeys = !serviceKeys.isEmpty();
        this.withinPlay = withinPlay;
    }

    public sealed interface Decision permits Ignored, Notice, Close, RequestRouting, SessionAnnouncement, MessageAccepted, CommandAccepted {}
    public record Ignored() implements Decision {}
    public record Notice(String translationKey) implements Decision {}
    public record Close(String translationKey) implements Decision {}
    /** A command awaiting the server's permission-aware argument parser. */
    public static final class RequestRouting implements Decision {
        private final AuthenticatedPlayChat origin;
        private final String command;
        private final SignedCommand signed;
        private final List<Signature> seen;
        private boolean consumed;
        private RequestRouting(AuthenticatedPlayChat origin,String command,SignedCommand signed,List<Signature> seen) {
            this.origin=origin; this.command=command; this.signed=signed; this.seen=List.copyOf(seen);
        }
        public String command() { return command; }
    }
    /** A signable argument identified by the server's command parser. */
    public record SignableArgument(String name,String text) {
        public SignableArgument { Objects.requireNonNull(name); Objects.requireNonNull(text); }
    }
    public record NamedMessage(String name,MessageAccepted message) {}
    public record CommandAccepted(String command,List<NamedMessage> arguments) implements Decision {
        public CommandAccepted { arguments=List.copyOf(arguments); }
    }
    public record SessionAnnouncement(PlayPlayerListPacket.Update tabUpdate) implements Decision {}

    public static final class MessageAccepted implements Decision {
        private final AuthenticatedPlayChat origin;
        private final LoginPackets.Profile profile;
        private final int index;
        private final String content;
        private final long timestampMs, salt;
        private final Optional<Signature> signature;
        private final List<Signature> lastSeen;
        private final boolean trusted;

        private MessageAccepted(AuthenticatedPlayChat origin, int index, String content, long timestampMs, long salt,
                                Optional<Signature> signature, List<Signature> lastSeen, boolean trusted) {
            this.origin=origin; this.profile=origin.profile; this.index=index; this.content=content;
            this.timestampMs=timestampMs; this.salt=salt; this.signature=signature; this.lastSeen=List.copyOf(lastSeen);
            this.trusted=trusted;
        }
        public LoginPackets.Profile profile() { return profile; }
        public int index() { return index; }
        public String content() { return content; }
        public long timestampMs() { return timestampMs; }
        public long salt() { return salt; }
        public Optional<Signature> signature() { return signature; }
        public List<Signature> lastSeen() { return lastSeen; }
        /** The signature verified and the signed message is within the original five-minute window. */
        public boolean trusted() { return trusted; }
        public boolean trustedAt(long nowMs) {
            return trusted && timestampMs>=nowMs-SignedChatValidation.MESSAGE_EXPIRES_MS;
        }
    }
    /** If closeKey is set, the packet precedes the disconnect, as in the original. */
    public record Outbound(byte[] packet, Optional<String> closeKey) {}
    private static final class ThreadBroker {
        private final AtomicReference<Thread> owner = new AtomicReference<>();
        void bind() {
            Thread current = Thread.currentThread();
            if (owner.get() != current && !owner.compareAndSet(null,current)) {
                throw new IllegalStateException("chat state belongs to its Play owner thread");
            }
        }
    }

    public void updateVisibility(ConfigurationPackets.ChatVisibility visibility) {
        check(); this.visibility = Objects.requireNonNull(visibility);
    }
    public UUID authenticatedId() { return profile.id(); }
    /** Only this exact verified conversation may opt into a secure-only owner route. */
    public boolean boundToSecureConversation(LoginConfigurationSession.Result result) {
        return connection==result && secure && hasTrustedKeys && withinPlay.getAsBoolean();
    }
    /** Dispatch only the three messages this adapter owns. Other Play handlers remain separate. */
    public static boolean supportsPacketId(int id) { return id==CHAT || id==ACK || id==SESSION; }
    /** Commands require a separate permission-aware parser and executor. */
    public static boolean supportsCommandPacketId(int id) { return id==COMMAND || id==SIGNED_COMMAND; }

    public Decision receive(byte[] body, long nowMs) throws ProtocolException {
        check();
        Inbound inbound;
        try { inbound=readInbound(body); }
        catch(ProtocolException malformed) {
            terminated=true;
            throw malformed;
        }
        return switch (inbound) {
            case Message message -> receiveMessage(message,nowMs);
            case Ack ack -> {
                try { lastSeen.applyOffset(ack.offset()); yield new Ignored(); }
                catch (ProtocolException invalid) { yield close(VALIDATION_FAILED); }
            }
            case SessionUpdate session -> receiveSession(session.session(),nowMs);
            case Command command -> illegal(command.command()) ? close("multiplayer.disconnect.illegal_characters")
                    : new RequestRouting(this,command.command(),null,List.of());
            case SignedCommand command -> {
                List<Signature> seen;
                try { seen=lastSeen.apply(command.seen()); }
                catch(ProtocolException invalid) { yield close(VALIDATION_FAILED); }
                yield illegal(command.command()) ? close("multiplayer.disconnect.illegal_characters")
                        : new RequestRouting(this,command.command(),command,seen);
            }
        };
    }

    /**
     * Validate a routed command using the signable arguments obtained from the authoritative
     * command parser for this source. The caller must execute only CommandAccepted and must
     * use its validated argument messages for signed delivery.
     */
    public Decision validateCommand(RequestRouting request,List<SignableArgument> expected,long nowMs) {
        check();
        if(request.origin!=this || request.consumed) throw new IllegalStateException("invalid command routing request");
        request.consumed=true;
        expected=List.copyOf(expected);
        if(request.signed==null) {
            if(secure && !expected.isEmpty()) return new Notice("chat.disabled.invalid_command_signature");
            var messages=new ArrayList<NamedMessage>();
            for(var arg:expected) messages.add(new NamedMessage(arg.name(),
                    new MessageAccepted(this,0,arg.text(),nowMs,0,Optional.empty(),List.of(),false)));
            return new CommandAccepted(request.command,messages);
        }
        var signed=request.signed;
        if(signed.arguments().isEmpty()) {
            if(secure && !expected.isEmpty()) return new Notice("chat.disabled.missingProfileKey");
            if(hasSession && !expected.isEmpty()) return new Notice("chat.disabled.missingProfileKey");
            var messages=new ArrayList<NamedMessage>();
            for(var arg:expected) messages.add(new NamedMessage(arg.name(),
                    new MessageAccepted(this,0,arg.text(),nowMs,0,Optional.empty(),List.of(),false)));
            return new CommandAccepted(request.command,messages);
        }
        var messages=new ArrayList<NamedMessage>();
        for(var supplied:signed.arguments()) {
            var found=expected.stream().filter(a->a.name().equals(supplied.name())).findFirst();
            if(found.isEmpty()) {
                validator.breakChain();
                return new Notice("chat.disabled.invalid_command_signature");
            }
            String text=found.orElseThrow().text();
            if(!hasSession) {
                if(secure) return new Notice("chat.disabled.missingProfileKey");
                messages.add(new NamedMessage(supplied.name(),new MessageAccepted(this,0,text,nowMs,0,Optional.empty(),List.of(),false)));
                continue;
            }
            var validation=validator.verifyNext(text,signed.timestampMs(),signed.salt(),
                    Optional.of(supplied.signature()),request.seen,nowMs);
            if(validation.failure().isPresent()) return failureNotice(validation.failure().orElseThrow());
            messages.add(new NamedMessage(supplied.name(),new MessageAccepted(this,validation.index(),text,
                    signed.timestampMs(),signed.salt(),Optional.of(supplied.signature()),request.seen,!validation.expired())));
        }
        for(var arg:expected) if(messages.stream().noneMatch(m->m.name().equals(arg.name())))
            return new Notice("chat.disabled.invalid_command_signature");
        return new CommandAccepted(request.command,messages);
    }

    /**
     * Parse with the live server permission level and validate against the resulting spans.
     * The executor must independently parse with current permissions before running the command.
     */
    public Decision validateCommand(RequestRouting request,int permission,
            Function<String,Set<String>> snapshotNames,long nowMs) {
        check();
        if(request.origin!=this || request.consumed) throw new IllegalStateException("invalid command routing request");
        List<CommandParser.SignableSpan> spans;
        try {
            spans=CommandParser.signableSpans(request.command,permission,snapshotNames,
                    request.signed!=null && !request.signed.arguments().isEmpty());
        } catch(CommandParser.UnsupportedArgument unavailable) {
            request.consumed=true;
            return new Notice("chat.disabled.invalid_command_signature");
        }
        return validateCommand(request,spans.stream()
                .map(s->new SignableArgument(s.name(),s.text())).toList(),nowMs);
    }

    /** Revalidate a plugin rewrite as an unsigned command, never reusing a signature
     * covering the old bytes or advancing the chat signature chain a second time. */
    public Decision validateRewrittenUnsigned(String command,int permission,Function<String,Set<String>> snapshotNames,long nowMs) {
        check();
        if(illegal(command))return new Notice("chat.disabled.invalid_command_signature");
        return validateCommand(new RequestRouting(this,command,null,List.of()),permission,snapshotNames,nowMs);
    }

    private static Notice failureNotice(SignedChatValidation.Failure failure) {
        return new Notice(switch(failure) {
            case NO_KEY, MISSING_SIGNATURE -> "chat.disabled.missingProfileKey";
            case EXPIRED_KEY -> "chat.disabled.expiredProfileKey";
            case BROKEN_CHAIN -> "chat.disabled.chain_broken";
            case OUT_OF_ORDER -> "chat.disabled.out_of_order_chat";
            case INVALID_SIGNATURE -> "chat.disabled.invalid_signature";
        });
    }

    private Decision receiveMessage(Message message, long nowMs) {
        List<Signature> seen;
        try { seen=lastSeen.apply(message.seen()); }
        catch (ProtocolException invalid) { return close(VALIDATION_FAILED); }
        if (illegal(message.message())) return close("multiplayer.disconnect.illegal_characters");
        if (visibility==ConfigurationPackets.ChatVisibility.HIDDEN) return new Notice("chat.disabled.options");
        if (!hasSession) {
            if (secure) return new Notice("chat.disabled.missingProfileKey");
            // Without a session the original discards the claimed signature, timestamp, salt and last-seen list.
            return new MessageAccepted(this,0,message.message(),nowMs,0,Optional.empty(),List.of(),false);
        }
        var v=validator.verifyNext(message.message(),message.timestampMs(),message.salt(),message.signature(),seen,nowMs);
        if(v.failure().isPresent()) return failureNotice(v.failure().get());
        return new MessageAccepted(this,v.index(),message.message(),message.timestampMs(),message.salt(),
                message.signature(),seen,!v.expired());
    }

    private Decision receiveSession(PlayPlayerListPacket.ChatSession c, long nowMs) {
        return switch (validator.offer(c)) {
            case UNCHANGED, IGNORED_NO_TRUST_KEYS -> new Ignored();
            case OLDER_EXPIRY -> close("multiplayer.disconnect.expired_public_key");
            case INVALID_CERTIFICATE -> close("multiplayer.disconnect.invalid_public_key_signature");
            case ACCEPTED -> {
                hasSession=true;
                var entry=new PlayPlayerListPacket.Entry(profile.id(),"",List.of(),
                        c.expiryMs()>=nowMs?Optional.of(c):Optional.empty(),PlayJoinPackets.GameMode.SURVIVAL,
                        false,0,Optional.empty(),0,false);
                yield new SessionAnnouncement(new PlayPlayerListPacket.Update(PlayPlayerListPacket.INITIALIZE_CHAT,List.of(entry)));
            }
        };
    }

    /**
     * Build one already-approved recipient packet. Deciding whether, to whom and when to deliver
     * is owned by the caller. Commit the returned packet to output in order, or close the transport.
     */
    public Optional<Outbound> deliver(MessageAccepted message, ChatType type, Optional<NbtCodec.Tag> shown,
                                      Mask filter) throws IOException {
        check();
        if (message.origin.owner.owner.get()!=Thread.currentThread() || !message.origin.withinPlay.getAsBoolean()) {
            throw new IllegalStateException("message not from an active Play owner");
        }
        if (visibility!=ConfigurationPackets.ChatVisibility.FULL || filter instanceof FullyFiltered) return Optional.empty();
        var packed=new ArrayList<PackedSignature>(message.lastSeen().size());
        for(var signature:message.lastSeen()) {
            int index=-1;
            for(int i=0;i<cache.size();i++) if(equal(cache.get(i),signature)) { index=i; break; }
            packed.add(new PackedSignature(index,index==-1?Optional.of(signature):Optional.empty()));
        }
        var signed=new Body(message.content(),message.timestampMs(),message.salt(),packed);
        byte[] body=writePlayerMessage(new PlayerMessage(globalIndex,message.profile().id(),message.index(),message.signature(),
                signed,shown,filter,type));
        globalIndex++;
        boolean tooMany=false;
        if(message.signature().isPresent()) {
            var current=message.signature().get();
            push(message.lastSeen(),current);
            tooMany=!lastSeen.addPending(current);
            if(tooMany) terminated=true;
        }
        return Optional.of(new Outbound(body,tooMany?Optional.of(TOO_MANY_PENDING):Optional.empty()));
    }

    private void push(List<Signature> prior,Signature current) {
        // Calcite pops the fresh list from the back and requeues overwritten, non-fresh entries
        // in their original order. Importantly, it does not deduplicate the fresh list itself.
        var queue=new ArrayDeque<>(prior);
        queue.addLast(current);
        var fresh=List.copyOf(queue);
        for(int i=0;i<CACHE_LIMIT && !queue.isEmpty();i++) {
            var next=queue.removeLast();
            if(i==cache.size()) cache.add(next);
            else {
                var old=cache.set(i,next);
                boolean contains=false;
                for(var candidate:fresh) if(equal(candidate,old)) { contains=true; break; }
                if(!contains) queue.addFirst(old);
            }
        }
    }
    private static boolean equal(Signature a,Signature b) { return Arrays.equals(a.bytes(),b.bytes()); }
    static boolean illegal(String text) {
        for(int i=0;i<text.length();i++) {
            char c=text.charAt(i);
            if(c<32 || c==127 || c=='§') return true;
        }
        return false;
    }
    private Decision close(String reason) { terminated=true; return new Close(reason); }
    private void check() {
        owner.bind();
        if(!withinPlay.getAsBoolean() || terminated) throw new IllegalStateException("chat session is no longer open");
    }
}
