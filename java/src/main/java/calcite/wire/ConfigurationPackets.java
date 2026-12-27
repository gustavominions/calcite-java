package calcite.wire;

import calcite.wire.MinecraftProtocol.State;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import static calcite.wire.MinecraftProtocol.State.CONFIGURATION;
import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;
import static calcite.wire.PacketRegistry.Direction.SERVERBOUND;

/** Codecs for the configuration packets ported from the pinned 26.4.1 upstream. */
public final class ConfigurationPackets {
    private ConfigurationPackets() {}
    private static final int MAX_STR = 32767;
    private static final int MAX_REGISTRY_ENTRIES = 65536;
    public enum ChatVisibility { FULL, SYSTEM, HIDDEN }
    public enum MainHand { LEFT, RIGHT }
    public enum ParticleStatus { ALL, DECREASED, MINIMAL }
    public record ClientInformation(String language, byte viewDistance, ChatVisibility chatVisibility,
                                    boolean chatColors, int modelCustomisation, MainHand mainHand,
                                    boolean textFiltering, boolean allowsListing, ParticleStatus particleStatus) {
        public static ClientInformation defaults() {
            return new ClientInformation("en_us", (byte) 2, ChatVisibility.FULL, true, 0, MainHand.RIGHT,
                    false, false, ParticleStatus.ALL);
        }
    }
    public record TagIds(String name, List<Integer> ids) {
        public TagIds { ids = List.copyOf(ids); }
    }
    public record RegistryTags(String registry, List<TagIds> tags) {
        public RegistryTags { tags = List.copyOf(tags); }
    }
    public record CustomPayload(String channel, byte[] bytes) {
        public CustomPayload { bytes = bytes.clone(); }
        public int size(){return bytes.length;}
        @Override public byte[] bytes() { return bytes.clone(); }
    }
    public record KnownPack(String namespace, String id, String version) {}
    public record RegistryEntry(String id, NbtCodec.Tag data) {}
    public record RegistryData(String id, List<RegistryEntry> entries) {
        public RegistryData { entries = List.copyOf(entries); }
    }

    private static PacketReader expect(byte[] packet, PacketRegistry.Direction direction, String name) throws ProtocolException {
        return expect(CONFIGURATION, packet, direction, name);
    }
    private static PacketReader expect(State state, byte[] packet, PacketRegistry.Direction direction, String name)
            throws ProtocolException {
        PacketReader r = new PacketReader(packet);
        if (!PacketRegistry.name(state, direction, r.varInt()).equals(name)) {
            throw new ProtocolException("Expected " + state.name().toLowerCase(Locale.ROOT) + " packet " + name);
        }
        return r;
    }
    private static PacketWriter header(PacketRegistry.Direction direction, String name) {
        return header(CONFIGURATION, direction, name);
    }
    private static PacketWriter header(State state, PacketRegistry.Direction direction, String name) {
        int id = PacketRegistry.id(state, direction, name);
        if (id < 0) throw new IllegalStateException("no pinned packet ID for " + name);
        return new PacketWriter().varInt(id);
    }

    public static String id(String value) throws ProtocolException {
        int colon = value.indexOf(':');
        String namespace = colon < 0 ? "" : value.substring(0, colon);
        String path = colon < 0 ? value : value.substring(colon + 1);
        if (namespace.isEmpty()) namespace = "minecraft";
        if (namespace.equals("..") || !validPart(namespace, false))
            throw new ProtocolException(calcite.data.JavaEscapes.escape("Non [a-z0-9_.-] character in namespace of identifier: " + namespace + ':' + path));
        if (!validPart(path, true))
            throw new ProtocolException(calcite.data.JavaEscapes.escape("Non [a-z0-9/._-] character in path of location: " + namespace + ':' + path));
        return colon > 0 ? value : namespace + ':' + path;
    }

    private static boolean validPart(String part, boolean path) {
        for (int i = 0; i < part.length(); i++) {
            char c = part.charAt(i);
            if (!(c >= 'a' && c <= 'z' || c >= '0' && c <= '9' || c == '_' || c == '.' || c == '-' || path && c == '/')) return false;
        }
        return true;
    }

    public static byte[] writeKnownPacks(PacketRegistry.Direction direction, List<KnownPack> packs) {
        Objects.requireNonNull(packs);
        if (packs.size() > 64) throw new IllegalArgumentException("known pack list exceeds 64");
        PacketWriter w = header(direction, "select_known_packs").varInt(packs.size());
        for (KnownPack pack : packs) w.string(pack.namespace(), MAX_STR).string(pack.id(), MAX_STR).string(pack.version(), MAX_STR);
        return w.toByteArray();
    }

    public static List<KnownPack> readKnownPacks(PacketRegistry.Direction direction, byte[] packet) throws ProtocolException {
        PacketReader r = expect(packet, direction, "select_known_packs");
        int n = r.count(64);
        var list = new ArrayList<KnownPack>(n);
        for (int i = 0; i < n; i++) list.add(new KnownPack(r.string(MAX_STR), r.string(MAX_STR), r.string(MAX_STR)));
        r.finish();
        return List.copyOf(list);
    }

    public static byte[] writeRegistry(RegistryData data) throws IOException {
        if (data.entries().size() > MAX_REGISTRY_ENTRIES) throw new ProtocolException("too many registry entries");
        PacketWriter w = header(CLIENTBOUND, "registry_data").string(id(data.id()), MAX_STR).varInt(data.entries().size());
        for (RegistryEntry e : data.entries()) {
            w.string(id(e.id()), MAX_STR).bool(e.data() != null);
            if (e.data() != null) w.raw(NbtCodec.writeNetwork(e.data()));
            if (w.size() > TcpFrameCodec.MAX_INFLATED_BYTES) throw new ProtocolException("registry packet over budget");
        }
        return w.toByteArray();
    }

    public static RegistryData readRegistry(byte[] packet) throws IOException {
        PacketReader r = expect(packet, CLIENTBOUND, "registry_data");
        String registry = id(r.string(MAX_STR));
        int n = r.count(MAX_REGISTRY_ENTRIES);
        var entries = new ArrayList<RegistryEntry>(Math.min(n, 1024));
        for (int i = 0; i < n; i++) {
            String name = id(r.string(MAX_STR));
            entries.add(new RegistryEntry(name, r.bool() ? NbtCodec.readNetwork(r, NbtCodec.DEFAULT_LIMITS) : null));
        }
        r.finish();
        return new RegistryData(registry, entries);
    }

    public static byte[] writeEnabledFeatures(List<String> features) throws ProtocolException {
        if (features.size() > MAX_REGISTRY_ENTRIES) throw new ProtocolException("too many feature flags");
        PacketWriter w = header(CLIENTBOUND, "update_enabled_features").varInt(features.size());
        for (String feature : features) {
            w.string(id(feature), MAX_STR);
            if (w.size() > TcpFrameCodec.MAX_INFLATED_BYTES) throw new ProtocolException("feature packet over budget");
        }
        return w.toByteArray();
    }

    public static List<String> readEnabledFeatures(byte[] packet) throws ProtocolException {
        PacketReader r = expect(packet, CLIENTBOUND, "update_enabled_features");
        int count = r.count(MAX_REGISTRY_ENTRIES);
        var features = new ArrayList<String>(Math.min(count, 1024));
        for (int i = 0; i < count; i++) features.add(id(r.string(MAX_STR)));
        r.finish();
        return List.copyOf(features);
    }

    private static final ChatVisibility[] VISIBILITIES = ChatVisibility.values();
    private static final ParticleStatus[] PARTICLES = ParticleStatus.values();

    public static byte[] writeClientInformation(ClientInformation client) {
        return writeClientInformationFields(header(SERVERBOUND, "client_information"), client).toByteArray();
    }

    public static ClientInformation readClientInformation(byte[] packet) throws ProtocolException {
        var r = expect(packet, SERVERBOUND, "client_information");
        var info = readClientInformationFields(r);
        r.finish();
        return info;
    }

    static PacketWriter writeClientInformationFields(PacketWriter output,ClientInformation value){
        return output.string(value.language(),16)
                .u8(Byte.toUnsignedInt(value.viewDistance())).varInt(value.chatVisibility().ordinal())
                .bool(value.chatColors()).u8(value.modelCustomisation()).varInt(value.mainHand().ordinal())
                .bool(value.textFiltering()).bool(value.allowsListing()).varInt(value.particleStatus().ordinal());
    }

    static ClientInformation readClientInformationFields(PacketReader input)throws ProtocolException{
        return new ClientInformation(input.string(16),(byte)input.u8(),
                VISIBILITIES[Math.floorMod(input.varInt(),VISIBILITIES.length)],input.bool(),input.u8(),
                input.varInt()==1?MainHand.RIGHT:MainHand.LEFT,input.bool(),input.bool(),
                PARTICLES[Math.floorMod(input.varInt(),PARTICLES.length)]);
    }

    public static byte[] writeBrand(PacketRegistry.Direction direction, String brand) throws ProtocolException {
        return header(direction, "custom_payload").string(id("minecraft:brand"), MAX_STR).string(brand, MAX_STR)
                .toByteArray();
    }

    public static byte[] writeCustomPayload(PacketRegistry.Direction direction,String name,byte[] bytes)throws ProtocolException{
        return writeCustomPayload(CONFIGURATION,direction,name,bytes);
    }
    public static byte[] writeCustomPayload(State state,PacketRegistry.Direction direction,String name,byte[] bytes)throws ProtocolException{
        if(state!=CONFIGURATION&&state!=State.PLAY)throw new IllegalArgumentException("not a custom payload state");
        if(bytes.length>(direction==SERVERBOUND?32767:1048576))throw new ProtocolException("custom payload too large");
        return header(state,direction,"custom_payload").string(id(name),MAX_STR).raw(bytes).toByteArray();
    }

    public static CustomPayload readCustomPayload(PacketRegistry.Direction direction, byte[] packet) throws ProtocolException {
        return readCustomPayload(CONFIGURATION,direction,packet);
    }
    public static CustomPayload readCustomPayload(State state,PacketRegistry.Direction direction,byte[] packet)throws ProtocolException{
        return readCustomPayload(state,direction,packet,0);
    }

    // CAL-3047/CAL-1424: native ServerboundCustomPayload reads mod_list
    // with ModListPayload's field bounds rather than the unknown-channel
    // 32767-byte limit. These are the existing authenticated transport
    // ceilings, not new packet budgets. Only the verified About owner opts in.
    static CustomPayload readVerifiedCustomPayload(State state,byte[] packet)throws ProtocolException{
        return readCustomPayload(state,SERVERBOUND,packet,state==CONFIGURATION?128*1024:65545);
    }
    private static CustomPayload readCustomPayload(State state,PacketRegistry.Direction direction,byte[] packet,
                                                    int verifiedDebugLimit)throws ProtocolException{
        if(state!=CONFIGURATION&&state!=State.PLAY)throw new IllegalArgumentException("not a custom payload state");
        var r=expect(state,packet,direction,"custom_payload");
        String channel = id(r.string(MAX_STR));
        if (channel.equals("minecraft:brand")) {
            String value = r.string(MAX_STR);
            r.finish();
            return new CustomPayload(channel, new PacketWriter().string(value, MAX_STR).toByteArray());
        }
        if(verifiedDebugLimit!=0&&channel.equals("minecraft:mod_list")&&r.remaining()>32767){
            // Keep the original bounded wire bytes after validating the
            // entire typed payload; no generic or callback cap expansion.
            if(packet.length>verifiedDebugLimit)throw new ProtocolException("custom payload exceeds verified transport budget");
            byte[] raw=r.rest(verifiedDebugLimit);
            ClientDebugInfo.validate(raw);
            return new CustomPayload(channel,raw);
        }
        return new CustomPayload(channel, r.rest(direction == SERVERBOUND ? 32767 : 1048576));
    }

    public static byte[] writeTags(List<RegistryTags> registries) throws ProtocolException {
        return writeTags(CONFIGURATION,registries);
    }

    public static byte[] writeTags(State state,List<RegistryTags> registries) throws ProtocolException {
        if(state!=CONFIGURATION&&state!=State.PLAY)throw new IllegalArgumentException("not a tag update state");
        sized(registries.size());
        var w = header(state,CLIENTBOUND, "update_tags").varInt(registries.size());
        for (RegistryTags registry : registries) {
            sized(registry.tags().size());
            w.string(id(registry.registry()), MAX_STR).varInt(registry.tags().size());
            for (TagIds tag : registry.tags()) {
                sized(tag.ids().size());
                w.string(id(tag.name()), MAX_STR).varInt(tag.ids().size());
                for (int id : tag.ids()) {
                    if (id < 0) throw new ProtocolException("negative tag entry ID");
                    w.varInt(id);
                }
                if (w.size() > TcpFrameCodec.MAX_INFLATED_BYTES) throw new ProtocolException("tag packet over budget");
            }
            if (w.size() > TcpFrameCodec.MAX_INFLATED_BYTES) throw new ProtocolException("tag packet over budget");
        }
        return w.toByteArray();
    }

    public static List<RegistryTags> readTags(byte[] packet) throws ProtocolException {
        return readTags(CONFIGURATION,packet);
    }

    public static List<RegistryTags> readTags(State state,byte[] packet) throws ProtocolException {
        if(state!=CONFIGURATION&&state!=State.PLAY)throw new IllegalArgumentException("not a tag update state");
        var r = expect(state,packet, CLIENTBOUND, "update_tags");
        int n = sized(r.count(MAX_REGISTRY_ENTRIES));
        var registries = new ArrayList<RegistryTags>(Math.min(n, 1024));
        for (int i = 0; i < n; i++) {
            String registry = id(r.string(MAX_STR));
            int count = sized(r.count(MAX_REGISTRY_ENTRIES));
            var tags = new ArrayList<TagIds>(Math.min(count, 1024));
            for (int j = 0; j < count; j++) {
                String name = id(r.string(MAX_STR));
                int entries = sized(r.count(MAX_REGISTRY_ENTRIES));
                var ids = new ArrayList<Integer>(Math.min(entries, 1024));
                for (int k = 0; k < entries; k++) ids.add(r.count(Integer.MAX_VALUE));
                tags.add(new TagIds(name, ids));
            }
            registries.add(new RegistryTags(registry, tags));
        }
        r.finish();
        return List.copyOf(registries);
    }

    private static int sized(int count) throws ProtocolException {
        if (count > MAX_REGISTRY_ENTRIES) throw new ProtocolException("configuration list exceeds budget");
        return count;
    }

    public enum ResourcePackAction {
        SUCCESSFULLY_LOADED, DECLINED, FAILED_DOWNLOAD, ACCEPTED, DOWNLOADED, INVALID_URL, FAILED_RELOAD, DISCARDED;
        public boolean isTerminal() { return this != ACCEPTED && this != DOWNLOADED; }
    }
    public record ResourcePackOffer(UUID id,String url,String hash,boolean required,Optional<NbtCodec.Tag> prompt) {
        public ResourcePackOffer {
            Objects.requireNonNull(id); Objects.requireNonNull(url); Objects.requireNonNull(hash); Objects.requireNonNull(prompt);
            if (url.length()>MAX_STR || hash.length()>40) throw new IllegalArgumentException("resource-pack field too long");
        }
    }
    public record ResourcePackReply(UUID id,ResourcePackAction action) {
        public ResourcePackReply { Objects.requireNonNull(id); Objects.requireNonNull(action); }
    }
    public record CustomClickAction(String id,Optional<NbtCodec.Tag> payload) {
        public CustomClickAction { Objects.requireNonNull(id); Objects.requireNonNull(payload); }
    }
    public static byte[] writeResourcePackOffer(ResourcePackOffer v) throws IOException {
        return writeResourcePackOffer(CONFIGURATION, v);
    }
    public static byte[] writeResourcePackOffer(State state, ResourcePackOffer v) throws IOException {
        var w=header(state,CLIENTBOUND,"resource_pack_push").uuid(v.id()).string(v.url(),MAX_STR).string(v.hash(),40)
                .bool(v.required()).bool(v.prompt().isPresent());
        if (v.prompt().isPresent()) w.raw(NbtCodec.writeNetwork(v.prompt().get()));
        if (w.size()>TcpFrameCodec.MAX_INFLATED_BYTES) throw new ProtocolException("resource-pack offer exceeds wire budget");
        return w.toByteArray();
    }
    public static ResourcePackOffer readResourcePackOffer(byte[] body) throws IOException {
        return readResourcePackOffer(CONFIGURATION, body);
    }
    public static ResourcePackOffer readResourcePackOffer(State state, byte[] body) throws IOException {
        var r=expect(state,body,CLIENTBOUND,"resource_pack_push");
        UUID id=r.uuid(); String url=r.string(MAX_STR), hash=r.string(40); boolean required=r.bool();
        Optional<NbtCodec.Tag> prompt=r.bool()?Optional.of(NbtCodec.readNetwork(r,NbtCodec.DEFAULT_LIMITS)):Optional.empty();
        r.finish(); return new ResourcePackOffer(id,url,hash,required,prompt);
    }
    public static byte[] writeResourcePackPop(State state, Optional<UUID> pack) {
        var w = header(state, CLIENTBOUND, "resource_pack_pop").bool(pack.isPresent());
        pack.ifPresent(w::uuid);
        return w.toByteArray();
    }
    public static Optional<UUID> readResourcePackPop(State state, byte[] body) throws ProtocolException {
        var r = expect(state, body, CLIENTBOUND, "resource_pack_pop");
        var pack = r.bool() ? Optional.of(r.uuid()) : Optional.<UUID>empty();
        r.finish();
        return pack;
    }
    public static byte[] writeResourcePackReply(ResourcePackReply v) {
        return writeResourcePackReply(CONFIGURATION,v);
    }
    public static byte[] writeResourcePackReply(State state,ResourcePackReply v) {
        return header(state,SERVERBOUND,"resource_pack").uuid(v.id()).varInt(v.action().ordinal()).toByteArray();
    }
    public static ResourcePackReply readResourcePackReply(byte[] p) throws ProtocolException {
        return readResourcePackReply(CONFIGURATION,p);
    }
    public static ResourcePackReply readResourcePackReply(State state,byte[] p) throws ProtocolException {
        var r=expect(state,p,SERVERBOUND,"resource_pack"); UUID id=r.uuid(); int action=r.varInt(); r.finish();
        if(action<0 || action>=PACK_ACTIONS.length) throw new ProtocolException("Unknown resource pack action");
        return new ResourcePackReply(id,PACK_ACTIONS[action]);
    }
    private static final ResourcePackAction[] PACK_ACTIONS=ResourcePackAction.values();

    public static byte[] writeCodeOfConduct(String text) {
        return header(CLIENTBOUND,"code_of_conduct").string(text,MAX_STR).toByteArray();
    }
    public static String readCodeOfConduct(byte[] packet) throws ProtocolException {
        var r = expect(packet,CLIENTBOUND,"code_of_conduct");
        String text = r.string(MAX_STR); r.finish(); return text;
    }
    public static byte[] acceptCodeOfConduct() {
        return header(SERVERBOUND,"accept_code_of_conduct").toByteArray();
    }
    public static void readAcceptedCodeOfConduct(byte[] packet) throws ProtocolException {
        expect(packet,SERVERBOUND,"accept_code_of_conduct").finish();
    }
    public static void readPong(byte[] packet) throws ProtocolException {
        var r = expect(packet,SERVERBOUND,"pong"); r.i32(); r.finish();
    }
    public static CustomClickAction readCustomClickAction(byte[] packet) throws IOException {
        return readCustomClickAction(CONFIGURATION,packet);
    }
    public static CustomClickAction readCustomClickAction(State state,byte[] packet) throws IOException {
        var r = expect(state,packet,SERVERBOUND,"custom_click_action");
        String action=id(r.string(MAX_STR));
        var inner = new PacketReader(r.byteArray(65536));
        // Pinned ClickPayload reads one tag from the bounded slice; extra bytes within that
        // declared slice are not treated as a new packet. The outer packet must be exhausted.
        var tag=NbtCodec.readNetwork(inner,new NbtCodec.Limits(16,32768,32768,32768));
        r.finish();
        return new CustomClickAction(action,tag==NbtCodec.End.INSTANCE?Optional.empty():Optional.of(tag));
    }
    public static long readKeepAliveReply(byte[] packet) throws ProtocolException {
        var r = expect(packet,SERVERBOUND,"keep_alive"); long value = r.i64(); r.finish(); return value;
    }
    public static void readCookieReply(byte[] packet) throws ProtocolException {
        var r = expect(packet,SERVERBOUND,"cookie_response");
        id(r.string(MAX_STR)); if (r.bool()) r.byteArray(5120); r.finish();
    }
    public static byte[] writeDisconnect(NbtCodec.Tag reason) throws IOException {
        return header(CLIENTBOUND,"disconnect").raw(NbtCodec.writeNetwork(reason)).toByteArray();
    }
    public static NbtCodec.Tag readDisconnect(byte[] packet) throws IOException {
        var r = expect(packet,CLIENTBOUND,"disconnect");
        var reason = NbtCodec.readNetwork(r,NbtCodec.DEFAULT_LIMITS); r.finish(); return reason;
    }

    public static byte[] finish() { return header(CLIENTBOUND, "finish_configuration").toByteArray(); }
    public static byte[] acceptedFinish() { return header(SERVERBOUND, "finish_configuration").toByteArray(); }
    public static void readAcceptedFinish(byte[] packet) throws ProtocolException {
        expect(packet, SERVERBOUND, "finish_configuration").finish();
    }
}
