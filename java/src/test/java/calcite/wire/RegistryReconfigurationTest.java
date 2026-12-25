package calcite.wire;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;
import static calcite.wire.PacketRegistry.Direction.SERVERBOUND;

public final class RegistryReconfigurationTest {
    private static final ConfigurationPackets.KnownPack VANILLA=
            new ConfigurationPackets.KnownPack("minecraft","core","26.4.1");

    static LoginConfigurationSession.Configuration replacement() throws Exception {
        var entries=List.of(
                new LoginConfigurationSession.RegistryValue("minecraft:baseline",new NbtCodec.StringTag("vanilla fixture"),VANILLA),
                new LoginConfigurationSession.RegistryValue("example:custom",new NbtCodec.IntTag(789),null));
        var tags=List.of(new ConfigurationPackets.RegistryTags("example:registry",
                List.of(new ConfigurationPackets.TagIds("example:selected",List.of(0,1,128)))));
        // The original registry-only reentry task skips these opening extras even when configured.
        var unusedConduct=List.of(new LoginConfigurationSession.Conduct("en_us","Not part of registry reload"));
        var unusedPack=Optional.of(new ConfigurationPackets.ResourcePackOffer(new UUID(0,666),"https://example.invalid/no.zip","",
                false,Optional.empty()));
        return new LoginConfigurationSession.Configuration("not sent",List.of("minecraft:vanilla"),List.of(VANILLA),
                List.of(new LoginConfigurationSession.Registry("example:registry",entries)),tags,unusedConduct,unusedPack);
    }

    static List<byte[]> reference() throws Exception {
        try(var r=new BufferedReader(new InputStreamReader(Objects.requireNonNull(
                RegistryReconfigurationTest.class.getResourceAsStream("/wire/registry-reload-779.hex")),
                StandardCharsets.US_ASCII))) {
            return r.lines().map(HexFormat.of()::parseHex).toList();
        }
    }

    private static RegistryReconfiguration state(AtomicBoolean alive,List<byte[]> nativeFrames) {
        var profile=new LoginPackets.Profile(new UUID(0,2),"Player",List.of());
        var result=new LoginConfigurationSession.Result(profile,ConfigurationPackets.ClientInformation.defaults(),
                Optional.of("original brand"),true);
        return new RegistryReconfiguration(result,List.of(VANILLA),nativeFrames.get(2),List.of(nativeFrames.get(5)),
                List.of(nativeFrames.get(6)),nativeFrames.get(7),false,alive::get);
    }

    public static void main(String[] args) throws Exception {
        var r=reference();
        check(r.size()==10,"native stage size");
        check(Arrays.equals(r.get(0),RegistryReconfiguration.startPacket())&&Arrays.equals(r.get(1),RegistryReconfiguration.ackPacket()),
                "native Play transitions");
        RegistryReconfiguration.readStart(r.get(0)); RegistryReconfiguration.readAck(r.get(1));
        check(ConfigurationPackets.readKnownPacks(CLIENTBOUND,r.get(2)).equals(List.of(VANILLA)),"known pack offer");
        check(ConfigurationPackets.readKnownPacks(SERVERBOUND,r.get(3)).equals(List.of(VANILLA))
                &&ConfigurationPackets.readKnownPacks(SERVERBOUND,r.get(4)).isEmpty(),"native accepted and declined known packs");

        var alive=new AtomicBoolean(true);
        var machine=state(alive,r);
        expectIllegal(()->machine.receive(r.get(1)));
        check(Arrays.equals(machine.begin().packets().getFirst(),r.get(0)),"explicit server initiation");
        var clone=machine.receive(r.get(1)).packets().getFirst();
        clone[0]=0;
        check(Arrays.equals(state(alive,r).begin().packets().getFirst(),r.get(0))&&r.get(2)[0]!=0,"no writable cached body");
        var data=machine.receive(r.get(3));
        check(data.resume().isEmpty()&&data.closeKey().isEmpty()&&data.packets().size()==3,"registry, tags, finish only");
        check(Arrays.equals(data.packets().get(0),r.get(5))&&Arrays.equals(data.packets().get(1),r.get(7))
                && Arrays.equals(data.packets().get(2),r.get(8)),"compact reentry exact");
        check(machine.receive(r.get(4)).packets().isEmpty(),"duplicate known packs do not append a second registry sync");
        var resume=machine.receive(r.get(9)).resume().orElseThrow();
        check(resume.connection().profile().id().equals(new UUID(0,2))&&resume.connection().clientBrand().orElseThrow().equals("original brand")
                &&resume.connection().acceptedAllKnownPacks(),"resume original identity and metadata");
        check(!machine.clientBrandSeen(),"a reload without brand keeps the next Play brand available");
        expectIllegal(()->machine.receive(r.get(9)));

        var brand=state(alive,r);brand.begin();brand.receive(r.get(1));
        check(brand.receive(ConfigurationPackets.writeBrand(SERVERBOUND,"new listener")).closeKey().isEmpty()
                &&brand.clientBrandSeen(),"old listener brand doesn't forbid a new registry leg");
        var repeated=brand.receive(ConfigurationPackets.writeBrand(SERVERBOUND,"new listener"));
        check(repeated.closeKey().orElseThrow().equals("disconnect.packetError"),"duplicate registry leg brand refused");
        var reentered=state(alive,r);reentered.begin();reentered.receive(r.get(1));
        reentered.receive(ConfigurationPackets.writeBrand(SERVERBOUND,"new listener"));
        reentered.receive(r.get(3));
        check(reentered.receive(r.get(9)).resume().orElseThrow().connection().clientBrand().orElseThrow().equals("new listener")
                &&reentered.clientBrandSeen(),"registry brand follows into new Play listener");

        var malformed=state(alive,r); malformed.begin();
        reject(()->malformed.receive(Arrays.copyOf(r.get(1),r.get(1).length+1)));
        check(malformed.phase()==RegistryReconfiguration.Phase.FAILED,"trailing Play ACK did not advance");
        expectIllegal(()->malformed.receive(r.get(1)));

        var early=state(alive,r); early.begin(); early.receive(r.get(1));
        reject(()->early.receive(r.get(9)));
        check(early.phase()==RegistryReconfiguration.Phase.FAILED,"premature finish did not resume");

        var exhausted=state(alive,r); exhausted.begin();
        var oldBytes=PlayMovementPackets.write(new PlayMovementPackets.TickEnd());
        for(int i=0;i<64;i++) check(exhausted.receive(oldBytes).packets().isEmpty(),"old Play drained bounded");
        reject(()->exhausted.receive(oldBytes));
        check(exhausted.phase()==RegistryReconfiguration.Phase.FAILED,"transition budget");
        deadlines(alive,r);
        alive.set(false);
        expectIllegal(()->state(alive,r).begin());
        System.out.println("RegistryReconfigurationTest: ten actual Calx packets, exact phase order and fail-closed protocol boundaries");
    }
    private static void deadlines(AtomicBoolean alive,List<byte[]> frames)throws Exception{
        var config=MinecraftProtocol.State.CONFIGURATION;
        var timeout=ConnectionPackets.disconnect(config,new NbtCodec.CompoundTag(
                java.util.Map.of("translate",new NbtCodec.StringTag("disconnect.timeout"))));
        var before=state(alive,frames);
        before.begin(0,24);
        check(before.tick(14_999).packets().isEmpty(),"do not challenge a closed listener");
        check(Arrays.equals(before.tick(15_000).packets().getFirst(),timeout),"old Play ACK timeout uses outbound CONFIG");
        var live=state(alive,frames);live.begin(0,24);live.receive(frames.get(1),14_999);
        check(live.tick(15_000).packets().isEmpty(),"new CONFIG timer does not inherit old deadline");
        check(live.tick(29_998).packets().isEmpty(),"CONFIG interval");
        byte[] ask=live.tick(29_999).packets().getFirst();
        check(ConnectionPackets.readKeepAlive(config,CLIENTBOUND,ask)==29_999,"CONFIG challenge on the new clock");
        live.receive(frames.get(3),30_030); // Finish closes the listener, not the unanswered challenge.
        live.receive(ConnectionPackets.keepAlive(config,SERVERBOUND,29_999),30_079);
        check(live.tick(44_999).packets().isEmpty(),"no further prompts while waiting for finish ACK");
        check(live.receive(frames.get(9),45_010).resume().orElseThrow().connection().latencyMillis()==38,
                "prior Play latency and last CONFIG sample survive resume");
        var late=state(alive,frames);late.begin(0,0);late.receive(frames.get(1),1_000);late.receive(frames.get(3),17_000);
        check(late.tick(31_999).packets().isEmpty()&&Arrays.equals(late.tick(32_000).packets().getFirst(),timeout),
                "finish has its own 15 s acknowledgement deadline");
        var wrong=state(alive,frames);wrong.begin(0,0);wrong.receive(frames.get(1),100);wrong.tick(15_100);
        check(Arrays.equals(wrong.receive(ConnectionPackets.keepAlive(config,SERVERBOUND,15_099),15_101).packets().getFirst(),timeout),
                "a stale challenge must not satisfy reload heartbeat");
    }

    @FunctionalInterface private interface Step { void run() throws Exception; }
    private static void expectIllegal(Step task) throws Exception {
        try { task.run(); } catch(IllegalStateException expected) { return; }
        throw new AssertionError("operation outside phase or scope");
    }
    private static void reject(Step task) throws Exception {
        try { task.run(); } catch(ProtocolException expected) { return; }
        throw new AssertionError("unexpected reentry acceptance");
    }
    private static void check(boolean ok,String why) { if(!ok) throw new AssertionError(why); }
}
