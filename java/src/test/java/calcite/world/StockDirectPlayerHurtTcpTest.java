package calcite.world;

import calcite.LocatorStockWorldFixture;
import calcite.runtime.*;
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
public final class StockDirectPlayerHurtTcpTest {
    private static final UUID SERVER=new UUID(798,1);
    private static final LoginPackets.Profile A=new LoginPackets.Profile(new UUID(798,2),"Alex",List.of()),
            B=new LoginPackets.Profile(new UUID(798,3),"Steve",List.of());
    private static void eq(Object expected,Object got){if(!Objects.equals(expected,got))throw new AssertionError(expected+" != "+got);}
    private static String name(byte[] p)throws Exception{
        return PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,new PacketReader(p).varInt());
    }
    private static SavedWorldTcpAdmissionTest.Client join(Socket socket,InetSocketAddress address,LoginPackets.Profile profile)throws Exception{
        socket.connect(address);socket.setSoTimeout(20000);var c=new SavedWorldTcpAdmissionTest.Client(socket);
        c.configure(profile,address.getPort(),profile.id(),SERVER,false);
        eq(true,Arrays.equals(c.read(),ConfigurationPackets.finish()));c.send(ConfigurationPackets.acceptedFinish());
        for(int i=0;i<1024;i++){
            var packet=c.read();
            switch(name(packet)){
                case "player_position"->{SavedWorldTcpAdmissionTest.ack(c,PlayJoinBootstrap.readPosition(packet));
                    c.send(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));}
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
                owner.stockGameRules().set("natural_health_regeneration",0);owner.bindFunctionRunner(command->{});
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
                var first=join(a,address,A);var attacker=join(b,address,B);
                long ready=tick.get()+32;
                SavedWorldTcpAdmissionTest.until(()->tick.get()>=ready&&playing.get().size()==2&&playing.get().stream().allMatch(
                        p->p.motion().loaded()&&!p.motion().awaitingTeleport()));
                attacker.send(PlayMovementPackets.write(new PlayMovementPackets.StatusOnly(1)));
                first.send(PlayMovementPackets.write(new PlayMovementPackets.StatusOnly(1)));
                int target=playing.get().stream().filter(p->p.id().equals(A.id())).findFirst().orElseThrow().entity();
                byte[] attack=new PacketWriter().varInt(PacketRegistry.id(MinecraftProtocol.State.PLAY,
                        PacketRegistry.Direction.SERVERBOUND,"attack")).varInt(target).toByteArray();
                attacker.send(attack);attacker.send(attack);
                var expected=new ArrayList<String>();int indicators=0,sweeps=0;
                int attackerId=playing.get().stream().filter(p->p.id().equals(B.id())).findFirst().orElseThrow().entity();
                int kind=registry.networkId("minecraft:damage_type","minecraft:player_attack").orElseThrow();
                byte[] damage=new PlayCombatPackets.Damage(target,kind,OptionalInt.of(attackerId),OptionalInt.of(attackerId),Optional.empty()).encode();
                int trackedDamage=0,otherHurt=0;
                var hurt=ScalarItemStacks.builtin().stockSoundId("minecraft:entity.player.hurt");
                var soundSeeds=LiveBlockPublications.soundSeeds();long hurtSeed=soundSeeds.getAsLong(),sweepSeed=soundSeeds.getAsLong(),missSeed=soundSeeds.getAsLong();
                var strong=ScalarItemStacks.builtin().stockSoundId("minecraft:entity.player.attack.strong");
                var sweep=ScalarItemStacks.builtin().stockSoundId("minecraft:entity.player.attack.sweep");
                var nodamage=ScalarItemStacks.builtin().stockSoundId("minecraft:entity.player.attack.nodamage");
                for(int i=0;i<2048&&!expected.contains("nodamage");i++){
                    var packet=attacker.read();String key=name(packet);
                    if(key.equals("chunk_batch_finished"))attacker.send(PlayWorldPackets.writeBatchAcknowledged(30));
                    if(key.equals("damage_event")){
                        eq(true,Arrays.equals(damage,packet));trackedDamage++;
                    }
                    if(key.equals("hurt_animation")&&((PlayCombatPackets.HurtAnimation)PlayCombatPackets.decode(packet)).entity()==target)
                        throw new AssertionError("victim-only hurt yaw leaked to attacker");
                    if(key.equals("sound")&&PlaySoundPackets.decode(packet) instanceof PlaySoundPackets.At sound&&sound.holder() instanceof PlaySoundPackets.Registered r){
                        if(r.registryId()==hurt){eq(PlaySoundPackets.Source.PLAYERS,sound.source());eq(hurtSeed,sound.seed());otherHurt++;}

                        if(r.registryId()==strong||r.registryId()==sweep||r.registryId()==nodamage){
                            eq(PlaySoundPackets.Source.PLAYERS,sound.source());
                            eq(r.registryId()==nodamage?missSeed:sweepSeed,sound.seed());
                            expected.add(r.registryId()==nodamage?"nodamage":r.registryId()==sweep?"sweep":"strong");
                        }
                    }
                    if(key.equals("level_particles")){
                        var p=PlayParticlePackets.decode(packet);
                        if(p.particle().type()==PlayParticlePackets.Type.DAMAGE_INDICATOR){eq(3,p.count());indicators++;}
                        if(p.particle().type()==PlayParticlePackets.Type.SWEEP_ATTACK){eq(0,p.count());sweeps++;}
                    }
                }
                eq(List.of("sweep","nodamage"),expected);eq(1,indicators);eq(1,sweeps);
                eq(1,trackedDamage);eq(1,otherHurt);
                int victimDamage=0,hurtYaw=0,combatEnter=0,velocity=0;boolean missed=false;
                var order=new ArrayList<String>();
                for(int i=0;i<2048&&!missed;i++){
                    var packet=first.read();String key=name(packet);
                    if(key.equals("chunk_batch_finished"))first.send(PlayWorldPackets.writeBatchAcknowledged(30));
                    if(key.equals("player_combat_enter")){combatEnter++;order.add(key);}
                    if(key.equals("damage_event")){eq(true,Arrays.equals(damage,packet));victimDamage++;order.add(key);}
                    if(key.equals("hurt_animation")){
                        var yaw=(PlayCombatPackets.HurtAnimation)PlayCombatPackets.decode(packet);
                        eq(target,yaw.entity());eq(179.99998F,yaw.yaw());hurtYaw++;order.add(key);
                    }
                    if(key.equals("set_entity_motion")){
                        var motion=(PlayEntityPackets.Velocity)PlayEntityPackets.read(packet);
                        if(motion.entity()==target){velocity++;order.add(key);}
                    }
                    if(key.equals("sound")&&PlaySoundPackets.decode(packet) instanceof PlaySoundPackets.At sound&&sound.holder() instanceof PlaySoundPackets.Registered r){
                        if(r.registryId()==hurt)throw new AssertionError("self-excluded hurt sound leaked to victim");
                        if(r.registryId()==sweep)order.add("sweep");
                        if(r.registryId()==nodamage)missed=true;
                    }
                }
                eq(true,missed);eq(1,victimDamage);eq(1,hurtYaw);eq(1,combatEnter);eq(1,velocity);
                eq(List.of("player_combat_enter","damage_event","hurt_animation","set_entity_motion","sweep"),order);

                SavedWorldTcpAdmissionTest.until(()->playing.get().stream().anyMatch(p->p.id().equals(A.id())&&p.health()==14F));
                stop.set(true);
                for(var c:List.of(first,attacker))try{while(!name(c.read()).equals("disconnect")){}}
                    catch(java.io.EOFException closed){}
            }catch(Throwable failure){failure.printStackTrace();throw failure;}finally{
                stop.set(true);var result=drive.get(40,TimeUnit.SECONDS);
                eq(2,result.exits().size());
                if(!result.exits().stream().allMatch(e->e.saved()&&e.failure().isEmpty()))throw new AssertionError(result.exits());
            }
        }
    }
    public static void main(String[] args)throws Exception{
        String cfg=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(cfg==null){StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(cfg);var temp=Files.createTempDirectory("stock-direct-victim-tcp");var root=temp.resolve("world");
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
                        new SavedPlayerPosition.Position(spawn.x()+.5+(profile.equals(A)?1.5:0),spawn.y(),spawn.z()+.5),new SavedPlayerPosition.Rotation(0,0)));
            }
            run(assets,root,Files.createDirectory(temp.resolve("logs")));
            var source=saves.load(B.id()).orElseThrow().data();var target=saves.load(A.id()).orElseThrow().data();
            eq(new FloatTag(14),target.children().get("Health"));
            eq(new FloatTag(.1F),source.children().get("foodExhaustionLevel"));
            eq(new FloatTag(.1F),target.children().get("foodExhaustionLevel"));
            var slots=(ListTag)source.children().get("Inventory");
            var sword=(CompoundTag)slots.elements().getFirst();
            eq(new IntTag(1),((CompoundTag)sword.children().get("components")).children().get("minecraft:damage"));
            var stats=new PlayerStatisticsFiles(root).load(B.id(),false).orElseThrow();
            eq(60,stats.value("minecraft:custom","minecraft:damage_dealt"));eq(1,stats.value("minecraft:used","minecraft:iron_sword"));
            var victimStats=new PlayerStatisticsFiles(root).load(A.id(),false).orElseThrow();
            eq(60,victimStats.value("minecraft:custom","minecraft:damage_taken"));
            System.out.println("actual encrypted direct target: tracked damage_event, victim-only combat enter/yaw/motion, other-only registered hurt sound, exact shared sound seed ordering, cold 60 damage-taken and .1 exhaustion");
        }finally{try(var walk=Files.walk(temp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
