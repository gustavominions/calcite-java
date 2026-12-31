package calcite.world;

import calcite.LocatorStockWorldFixture;
import calcite.runtime.*;
import calcite.game.Vec3;
import calcite.test.StandaloneSkip;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import java.net.*;
import java.nio.file.*;
import java.time.Clock;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Existing authenticated encrypted TCP peers, not an artificial hit or command. */
public final class StockResidentPrimaryMeleeTcpTest {
    private static final UUID SERVER=new UUID(797,1),COW=new UUID(797,7);
    private static final LoginPackets.Profile A=new LoginPackets.Profile(new UUID(797,2),"Alex",List.of()),
            B=new LoginPackets.Profile(new UUID(797,3),"Steve",List.of());
    private static ListTag vector(Vec3 v){return new ListTag(6,List.of(new DoubleTag(v.x()),new DoubleTag(v.y()),new DoubleTag(v.z())));}
    private static void eq(Object expected,Object got){if(!Objects.equals(expected,got))throw new AssertionError(expected+" != "+got);}
    private static String name(byte[] p)throws Exception{
        return PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,new PacketReader(p).varInt());
    }
    private static SavedWorldTcpAdmissionTest.Client join(Socket socket,InetSocketAddress address,LoginPackets.Profile profile,Map<UUID,Integer> residents)throws Exception{
        socket.connect(address);socket.setSoTimeout(20000);var c=new SavedWorldTcpAdmissionTest.Client(socket);
        c.configure(profile,address.getPort(),profile.id(),SERVER,false);
        eq(true,Arrays.equals(c.read(),ConfigurationPackets.finish()));c.send(ConfigurationPackets.acceptedFinish());
        for(int i=0;i<1024;i++){
            var packet=c.read();
            switch(name(packet)){
                case "player_position"->{SavedWorldTcpAdmissionTest.ack(c,PlayJoinBootstrap.readPosition(packet));
                    c.send(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));}
                case "add_entity"->{var row=PlayEntityPackets.read(packet);if(row instanceof PlayEntityPackets.Spawn mob)residents.put(mob.uuid(),mob.entity());}
                case "chunk_batch_finished"->{c.send(PlayWorldPackets.writeBatchAcknowledged(30));return c;}
                default->{}
            }
        }
        throw new AssertionError("no actual stock peer admission");
    }
    private static void run(Path assets,Path root,Path logs)throws Exception{
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var rate=new TickRate();var tab=new PlayRecipePackets.BookTab(false,false);
        var recipes=new PreparedJoinPresentation.Recipes(new PlayRecipePackets.Update(List.of(),PlayRecipePackets.RegistryEntries.empty()),
                new PlayRecipePackets.BookSettings(tab,tab,tab,tab),new PlayRecipePackets.BookAdd(PlayRecipePackets.RegistryEntries.empty(),true));
        var effects=new PlayerEffectPresentation.Snapshot(List.of(),List.of(),new PlayerEffectPresentation.Appearance(false,false,List.of(),null));
        var policy=new PreparedCohortService.Policy("calcite-fixture",SERVER,32,true,rate,()->17L,2,2000,Duration.ofSeconds(8));
        var stop=new AtomicBoolean();var tick=new AtomicLong();
        var playing=new AtomicReference<List<PreparedCohortService.Player>>(List.of());
        var observer=new PreparedCohortService.AfterTick(){
            public void worldOpened(PreparedCohortService.TicketedWorld owner){
                owner.stockGameRules().set("random_tick_speed",0);owner.stockGameRules().set("spawn_mobs",0);
                owner.stockGameRules().set("natural_health_regeneration",0);owner.stockGameRules().set("mob_drops",0);owner.bindFunctionRunner(command->{});
            }
            public boolean continuePlaying(long now,List<PreparedCohortService.Player> players){
                tick.set(now);playing.set(players);return !stop.get();
            }
        };
        var publications=new LiveBlockPublications();var factory=LocatorStockWorldFixture.factory(assets,registry,publications,rate);
        var current=new WireServer.Status(2,0,"melee receipt fixture");
        try(var listener=PreparedCohortListener.bind(new InetSocketAddress("127.0.0.1",0),200,30000,2);
            var service=Executors.newSingleThreadExecutor()){
            var address=listener.boundAddress();
            var drive=service.submit(()->PreparedCohortService.runWithTicketedWorld(listener,root,registry,
                    (player,digest,ip)->List.of(A,B).stream().filter(p->p.name().equals(player)).findFirst(),policy,
                    (ack,placed)->new PreparedJoinPresentation.OwnerView(current,0,2,0,rate.snapshot(),recipes,effects,
                            new PreparedOverworldEnvironment.Levels(0,0,0,0),new PlayLevelInfoPackets.Content(0,0,
                            Collections.nCopies(46,PlayLevelInfoPackets.Stack.empty()),PlayLevelInfoPackets.Stack.empty())),observer,
                    factory,publications,null,new PreparedCohortService.RescueOptions(logs,32L<<20)));
            try(var a=new Socket();var b=new Socket()){
                var residentIds=new HashMap<UUID,Integer>();var first=join(a,address,A,residentIds);var attacker=join(b,address,B,residentIds);
                long ready=tick.get()+32;
                SavedWorldTcpAdmissionTest.until(()->tick.get()>=ready&&playing.get().size()==2&&playing.get().stream().allMatch(
                        p->p.motion().loaded()&&!p.motion().awaitingTeleport()));
                attacker.send(PlayMovementPackets.write(new PlayMovementPackets.StatusOnly(1)));
                for(int i=0;i<1024&&!residentIds.containsKey(COW);i++){
                    var packet=attacker.read();String key=name(packet);
                    if(key.equals("chunk_batch_finished"))attacker.send(PlayWorldPackets.writeBatchAcknowledged(30));
                    if(key.equals("add_entity")&&PlayEntityPackets.read(packet) instanceof PlayEntityPackets.Spawn mob)
                        residentIds.put(mob.uuid(),mob.entity());
                }
                int target=Objects.requireNonNull(residentIds.get(COW));
                int actor=playing.get().stream().filter(p->p.id().equals(B.id())).findFirst().orElseThrow().entity();
                int type=registry.networkId("minecraft:damage_type","minecraft:player_attack").orElseThrow();
                byte[] direct=new PlayCombatPackets.Damage(target,type,OptionalInt.of(actor),OptionalInt.of(actor),Optional.empty()).encode();
                byte[] attack=new PacketWriter().varInt(PacketRegistry.id(MinecraftProtocol.State.PLAY,
                        PacketRegistry.Direction.SERVERBOUND,"attack")).varInt(target).toByteArray();
                attacker.send(attack);attacker.send(attack);
                var expected=new ArrayList<String>();int indicators=0,sweeps=0,damage=0;
                var strong=ScalarItemStacks.builtin().stockSoundId("minecraft:entity.player.attack.strong");
                var sweep=ScalarItemStacks.builtin().stockSoundId("minecraft:entity.player.attack.sweep");
                var nodamage=ScalarItemStacks.builtin().stockSoundId("minecraft:entity.player.attack.nodamage");
                for(int i=0;i<2048&&!expected.contains("nodamage");i++){
                    var packet=attacker.read();String key=name(packet);
                    if(key.equals("chunk_batch_finished"))attacker.send(PlayWorldPackets.writeBatchAcknowledged(30));
                    if(key.equals("damage_event")&&Arrays.equals(packet,direct)){damage++;expected.add("damage");}
                    if(key.equals("entity_event")){
                        var e=PlayJoinBootstrap.readEntityEvent(packet);
                        if(e.entityId()==target&&e.event()==2)throw new AssertionError("generic hurt status after native direct damage");
                    }
                    if(key.equals("sound")&&PlaySoundPackets.decode(packet) instanceof PlaySoundPackets.At sound&&sound.holder() instanceof PlaySoundPackets.Registered r){
                        if(r.registryId()==strong||r.registryId()==sweep||r.registryId()==nodamage){
                            eq(PlaySoundPackets.Source.PLAYERS,sound.source());
                            expected.add(r.registryId()==nodamage?"nodamage":r.registryId()==sweep?"sweep":"strong");
                        }
                    }
                    if(key.equals("level_particles")){
                        var p=PlayParticlePackets.decode(packet);
                        if(p.particle().type()==PlayParticlePackets.Type.DAMAGE_INDICATOR){eq(3,p.count());indicators++;}
                        if(p.particle().type()==PlayParticlePackets.Type.SWEEP_ATTACK){eq(0,p.count());sweeps++;}
                    }
                }
                eq(List.of("damage","sweep","nodamage"),expected);eq(1,indicators);eq(1,sweeps);eq(1,damage);
                boolean seen=false;
                for(int i=0;i<2048&&!seen;i++){
                    var packet=first.read();String key=name(packet);
                    if(key.equals("chunk_batch_finished"))first.send(PlayWorldPackets.writeBatchAcknowledged(30));
                    if(key.equals("damage_event")&&Arrays.equals(packet,direct))seen=true;
                }
                eq(true,seen);
                stop.set(true);
                for(var c:List.of(first,attacker))try{while(!name(c.read()).equals("disconnect")){}}
                    catch(java.io.EOFException closed){}
            }finally{
                stop.set(true);var result=drive.get(40,TimeUnit.SECONDS);
                eq(2,result.exits().size());
                if(!result.exits().stream().allMatch(e->e.saved()&&e.failure().isEmpty()))throw new AssertionError(result.exits());
            }
        }
    }
    public static void main(String[] args)throws Exception{
        String cfg=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(cfg==null){StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(cfg);var temp=Files.createTempDirectory("stock-resident-primary-tcp");var root=temp.resolve("world");
        try{
            StockWorldInitializer.createFlat(root,assets,42);var spawn=LevelDatFile.readCurrent(root).spawn().pos();
            var saves=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
            for(var profile:List.of(A,B)){
                var fields=new HashMap<String,Tag>();
                fields.put("Health",new FloatTag(20));fields.put("foodLevel",new IntTag(15));fields.put("foodSaturationLevel",new FloatTag(0));
                fields.put("Air",new ShortTag((short)300));
                if(profile.equals(B))fields.put("Inventory",new ListTag(10,List.of(new CompoundTag(Map.of(
                        "Slot",new ByteTag((byte)0),"id",new StringTag("minecraft:iron_sword"),"count",new IntTag(1))))));
                saves.save(profile.id(),PlayerSaveFiles.withPose(new CompoundTag(fields),"minecraft:overworld",
                        new SavedPlayerPosition.Position(spawn.x()+.5+(profile.equals(A)?6:0),spawn.y(),spawn.z()+.5),new SavedPlayerPosition.Rotation(0,0)));
            }
            var at=new Vec3(spawn.x()+2.0,spawn.y()+.25,spawn.z()+.5);
            var row=new LinkedHashMap<String,Tag>();row.put("id",new StringTag("minecraft:cow"));row.put("UUID",new IntArrayTag(new int[]{0,797,0,7}));
            row.put("Pos",vector(at));row.put("Motion",vector(new Vec3(0,0,0)));row.put("NoAI",new ByteTag((byte)1));
            row.put("NoGravity",new ByteTag((byte)1));row.put("PersistenceRequired",new ByteTag((byte)1));
            row.put("Silent",new ByteTag((byte)1));row.put("Health",new FloatTag(10));
            row.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
            var disk=new ItemEntityAnvil(root.resolve("dimensions/minecraft/overworld/entities"));var column=ChunkPos.containing(at.x(),at.z());
            disk.initializeIfAbsent(column,List.of(new CompoundTag(row)),1,()->{});
            run(assets,root,Files.createDirectory(temp.resolve("logs")));
            var cow=disk.read(column).entities().stream().filter(m->COW.equals(calcite.game.EntityUuids.read(m.children().get("UUID")))).findFirst().orElseThrow();
            eq(new FloatTag(4),cow.children().get("Health"));eq(B.id(),calcite.game.EntityUuids.read(cow.children().get("last_hurt_by_player")));
            var source=saves.load(B.id()).orElseThrow().data();var target=saves.load(A.id()).orElseThrow().data();
            eq(new ShortTag((short)-20),source.children().get("Fire"));eq(new ShortTag((short)-20),target.children().get("Fire"));
            eq(new FloatTag(20),target.children().get("Health"));
            eq(new FloatTag(.1F),source.children().get("foodExhaustionLevel"));
            var slots=(ListTag)source.children().get("Inventory");
            var sword=(CompoundTag)slots.elements().getFirst();
            eq(new IntTag(1),((CompoundTag)sword.children().get("components")).children().get("minecraft:damage"));
            var stats=new PlayerStatisticsFiles(root).load(B.id(),false).orElseThrow();
            eq(60,stats.value("minecraft:custom","minecraft:damage_dealt"));eq(1,stats.value("minecraft:used","minecraft:iron_sword"));
            System.out.println("actual authenticated stock resident attack: source-bearing damage event on both existing paired viewers, sweep/indicator/refused cooldown sound, cold cow health and credit, attacker wear, 60 damage-dealt and .1 exhaustion");
        }finally{try(var walk=Files.walk(temp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
