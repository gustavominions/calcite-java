package calcite.runtime;

import calcite.LocatorStockWorldFixture;
import calcite.game.*;
import calcite.game.AuthoritativeMovement.*;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.*;

/** Native direct target owner, real armor/status/stat and physical source receipts. */
public final class StockDirectPlayerHurtTest {
    private static final UUID PLAYER=new UUID(63,890);
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final calcite.game.BlockPos SENSOR=new calcite.game.BlockPos(14,80,10);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int VICTIM=17,ACTOR=31;
    private static final Vec3 AT=new Vec3(8.125,80.5,7.75),OLD=new Vec3(.08,.23,-.04);
    private static final List<PlayerInventory.Equipment> ARMOR=List.of(PlayerInventory.Equipment.FEET,
            PlayerInventory.Equipment.LEGS,PlayerInventory.Equipment.CHEST,PlayerInventory.Equipment.HEAD);
    private static final CompoundTag SAVED=new CompoundTag(Map.of("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION)));
    private record Case(int shape,long seed,List<String> names,int amp,boolean immune,boolean ground,float yaw,Vec3 source,
                        float hp,float absorption){}
    private static Case profile(int shape,long seed){
        var names=switch(shape){
            case 4->List.of("air","air","iron_chestplate","air");
            case 5->List.of("iron_boots","air","air","air");
            case 6->List.of("iron_boots","iron_leggings","iron_chestplate","iron_helmet");
            case 13->List.of("netherite_boots","netherite_leggings","netherite_chestplate","netherite_helmet");
            default->List.of("air","air","air","air");
        };
        var offset=seed==0?new Vec3(1.75,0,0):seed==333?new Vec3(-2.125,0,.375):new Vec3(.125,0,-1.875);
        var source=new Vec3(AT.x()+offset.x(),AT.y(),AT.z()+offset.z());
        return new Case(shape,seed,names,shape==8?1:-1,shape==10,shape!=14,seed==0?0F:seed==333?83.25F:-179.9F,
                source,shape==9?1F:20F,shape==7?4F:shape==12?3.25F:0F);
    }
    private static Stack item(String name,int damage){
        return name.equals("air")?null:new Stack(StockItemData.id("minecraft:"+name),1,
                damage==0?List.of():List.of(new Change(Component.DAMAGE,new NumberValue(damage))));
    }
    private static Snapshot motion(Vec3 at,Mode mode,boolean ground,float yaw,Vec3 velocity){
        var physics=new Physics(at,velocity,ground,false,false,false,null,false);
        return new Snapshot(physics,new Angles(yaw,0),new Profile(mode,Abilities.SURVIVAL,Posture.ON_FOOT,Body.PLAYER),
                at,at,velocity,0,0,0,false,0,true,false);
    }
    private static void eq(Object expected,Object actual){if(!Objects.equals(expected,actual))throw new AssertionError(expected+" != "+actual);}
    private static void check(boolean x,String label){if(!x)throw new AssertionError(label);}
    private static void packet(DataOutputStream out,int type,byte[] b){try{out.writeInt(type);out.writeInt(b.length);out.write(b);}
        catch(IOException failure){throw new UncheckedIOException(failure);}}
    private static int kind(PinnedVanillaRegistrySnapshot registry){return registry.networkId("minecraft:damage_type","minecraft:player_attack").orElseThrow();}
    private static final class BodyOwner {
        final Case c;final StockPlayInventoryOwner inv;final StockPlayVitals vitals;final StockLevelRandom random;final java.util.function.LongSupplier seeds;
        final PlayerStatistics stats=new PlayerStatistics(false);final Snapshot from,at;
        final StockDirectPlayerHurt.CombatInterval combat=new StockDirectPlayerHurt.CombatInterval();
        final int damageKind;
        long tick;int posts;
        BodyOwner(Case c,int kind,java.util.function.LongSupplier seeds)throws Exception{
            this.c=c;damageKind=kind;this.seeds=seeds;
            var mode=c.immune?Mode.CREATIVE:Mode.SURVIVAL;
            var fields=new LinkedHashMap<String,Tag>(SAVED.children());
            fields.put("Health",new FloatTag(c.hp));fields.put("AbsorptionAmount",new FloatTag(c.absorption));
            if(c.amp>=0||c.absorption>0){
                var ef=new HashMap<String,Tag>();
                ef.put("id",new StringTag(c.amp>=0?"minecraft:resistance":"minecraft:absorption"));ef.put("duration",new IntTag(-1));ef.put("show_icon",new ByteTag((byte)1));
                if(c.amp>=0)ef.put("amplifier",new ByteTag((byte)c.amp));
                fields.put("active_effects",new ListTag(10,List.of(new CompoundTag(ef))));
            }
            var saved=new CompoundTag(fields);
            inv=new StockPlayInventoryOwner(saved,0,()->true);inv.ingress().attach();inv.withMode(()->mode);inv.bindStatistics(stats);
            random=new StockLevelRandom(c.seed);inv.bindDamageRandom(()->random);
            for(int i=0;i<ARMOR.size();i++){
                var stack=item(c.names.get(i),c.shape==5&&i==0?194:0);
                if(stack!=null)inv.inventory().setWorn(ARMOR.get(i),stack);
            }
            vitals=new StockPlayVitals(saved,new LivePlayerEnvironment.Rules(true,true,true),()->mode);
            vitals.bindOtherStockDamage(()->combat.other(tick));
            from=motion(c.source,Mode.SURVIVAL,true,0,new Vec3(0,0,0));at=motion(AT,mode,c.ground,c.yaw,OLD);
        }
        StockDirectPlayerHurt owner(DataOutputStream out,Runnable sourcePost){
            double res=Math.clamp(StockEquipmentSlots.attribute(inv.equipment(),"minecraft:knockback_resistance",0),0,1);
            check(StockDirectPlayerHurt.supports(from,at,res,inv.equipment()),"chosen ordinary direct source");
            return new StockDirectPlayerHurt(inv,vitals,seeds,new StockDirectPlayerHurt.Output(){
                public void self(byte[] b){packet(out,1,b);}
                public void visible(byte[] b){packet(out,2,b);}
                public void soundOther(byte[] b){packet(out,3,b);}
                public void velocity(Vec3 v){
                    try{self(PlayEntityPackets.write(new PlayEntityPackets.Velocity(VICTIM,false,new PackedVelocity.Vec(v.x(),v.y(),v.z()))));}
                    catch(ProtocolException e){throw new UncheckedIOException(e);}
                }
                public void worn(){}
                public void damagePost(){posts++;packet(out,4,new byte[0]);sourcePost.run();}
            },combat,tick,ACTOR,VICTIM,damageKind,from,at,res);
        }
        void cold(PlayerSaveFiles files,PlayerStatisticsFiles statsFiles)throws Exception{
            var data=StockPlayVitals.merge(StockPlayerSlots.write(SAVED,inv.inventory(),0),vitals.snapshot());
            files.save(PLAYER,data);statsFiles.save(PLAYER,stats);
            var raw=files.load(PLAYER).orElseThrow().data();
            var i=new StockPlayInventoryOwner(raw,0,()->true);var v=new StockPlayVitals(raw);
            eq(inv.inventory().snapshot(0),i.inventory().snapshot(0));eq(vitals.health(),v.health());
            eq(vitals.status().absorption(),v.status().absorption());eq(vitals.status().exhaustion(),v.status().exhaustion());
            var loaded=statsFiles.load(PLAYER,false).orElseThrow();
            for(String stat:List.of("damage_taken","damage_absorbed","damage_resisted"))
                eq(stats.value("minecraft:custom","minecraft:"+stat),loaded.value("minecraft:custom","minecraft:"+stat));
            for(String name:c.names)eq(stats.value("minecraft:broken","minecraft:"+name),loaded.value("minecraft:broken","minecraft:"+name));
        }
    }
    private static void sensor(Path assets,Path root,PinnedVanillaRegistrySnapshot registry,CompoundTag expected)throws Exception{
        StockWorldInitializer.createFlat(root,assets,42);
        var terrain=root.resolve("dimensions/minecraft/overworld/region");
        var empty=new CompoundTag(Map.of("selector",new CompoundTag(Map.of("tick",new LongTag(-1))),"event_delay",new IntTag(0)));
        var sensorRow=new CompoundTag(Map.of("id",new StringTag("minecraft:sculk_sensor"),"x",new IntTag(SENSOR.x()),"y",new IntTag(SENSOR.y()),
                "z",new IntTag(SENSOR.z()),"last_vibration_frequency",new IntTag(0),"listener",empty));
        for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++){
            var p=new ChunkPos(dx,dz);var doc=ChunkNbtDocument.createFull(p,-4);
            var fields=new LinkedHashMap<>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));
            if(p.equals(CENTER)){
                fields.put("block_entities",new ListTag(10,List.of(sensorRow)));doc=doc.withTag(new CompoundTag(fields));
                var cells=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
                cells.set(SENSOR.x(),SENSOR.y()&15,SENSOR.z(),R.blockStates().decode(new StringTag("minecraft:sculk_sensor")));
                doc=doc.withSection(ChunkSectionNbt.create(5).withPalette(cells.kind(),R.blockStates(),cells));
            }else doc=doc.withTag(new CompoundTag(fields));
            try(var region=AnvilRegionFile.open(terrain,p.regionX(),p.regionZ(),true)){doc.writeTo(region,AnvilCompression.DEFLATE,1);}
        }
        try(var save=SavedWorldStart.open(root)){
            save.registry(registry);var pubs=new LiveBlockPublications();
            try(var world=LocatorStockWorldFixture.factory(assets,registry,pubs,new TickRate()).open(save)){
                world.bindEntityIds(new StockEntityIds(),12345L);world.bindFunctionRunner(v->{});
                world.stockGameRules().set("random_tick_speed",0);world.stockGameRules().set("spawn_mobs",0);
                var level=world.level(DIM);var holds=new ArrayList<AutoCloseable>();
                level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new ChunkTickets.Ticket(ChunkTickets.Type.FORCED,31))));
                try{
                    for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++)holds.add(level.holdSpawn(new ChunkPos(dx,dz)));
                    for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++){
                        var p=new ChunkPos(dx,dz);long end=System.nanoTime()+30_000_000_000L;
                        while(!level.available(p)){level.settleBetweenTicks();level.startWork(p,true);level.startWork(p,false);
                            if(System.nanoTime()>end)throw new AssertionError("held column");Thread.sleep(1);}
                    }
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var hooks=world.liveHooks(DIM).orElseThrow();
                    hooks.productionArrowVibrationSources(world.liveItems(DIM).orElseThrow(),Set.of(PLAYER));
                    var body=new BodyOwner(profile(0,0),kind(registry),hooks.stockLevelSoundSeeds());
                    var out=new DataOutputStream(new ByteArrayOutputStream());
                    var owner=body.owner(out,()->hooks.postStockPlayerDamage(PLAYER,AT));
                    var hit=owner.hit(6,true);owner.complete(hit);
                    eq(14F,body.vitals.health());eq(expected,hooks.world().blockEntity(SENSOR).orElseThrow().children().get("listener"));
                    hooks.world().flush();
                }finally{for(var h:holds)h.close();}
            }
        }
        try(var region=AnvilRegionFile.openReadOnly(terrain,0,0)){
            var doc=ChunkNbtDocument.readFrom(region,CENTER).orElseThrow();
            var row=(CompoundTag)((ListTag)doc.tag().children().get("block_entities")).elements().getFirst();
            eq(expected,row.children().get("listener"));
        }
    }
    public static void main(String[] args)throws Exception{
        String cfg=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(cfg==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        Path assets=Path.of(cfg);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        List<String> rows;String inspect;CompoundTag listener;
        try(var in=Objects.requireNonNull(StockDirectPlayerHurtTest.class.getResourceAsStream("stock-direct-player-hurt-native.tsv"))){
            var all=new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().toList();
            rows=all.stream().filter(s->!s.startsWith("inspect")&&!s.startsWith("sensor")).toList();
            inspect=all.stream().filter(s->s.startsWith("inspect")).findFirst().orElseThrow().split("\t")[1];
            listener=(CompoundTag)NbtCodec.readNetwork(HexFormat.of().parseHex(all.getLast().split("\t")[1]));
        }
        var temp=Files.createTempDirectory("stock-direct-hurt");int cases=0,full=0,excess=0,ignore=0,total=0,posts=0;
        try{
            var files=new PlayerSaveFiles(temp.resolve("players/data"),Clock.systemUTC());var statsFiles=new PlayerStatisticsFiles(temp);
            for(int shape=0;shape<16;shape++)for(long seed:new long[]{0,333,-1}){
                var c=profile(shape,seed);var body=new BodyOwner(c,kind(registry),LiveBlockPublications.soundSeeds());
                var bytes=new ByteArrayOutputStream();var out=new DataOutputStream(bytes);
                for(int turn=0;turn<(shape==2||shape==3||shape==11?2:1);turn++){
                    if(shape==11&&turn==1){
                        body.tick=301;body.combat.tick(301,true,p->packet(out,1,p));
                        for(int age=0;age<301;age++)body.vitals.tick(2,false);
                    }
                    float dmg=shape==2?(turn==0?3F:5F):shape==3?(turn==0?4F:3F):shape==12?1.7F:shape==6||shape==13?11.25F:6F;
                    var effectBytes=new ByteArrayOutputStream();var effects=new DataOutputStream(effectBytes);
                    var owner=body.owner(effects,()->{});
                    var result=owner.hit(dmg,true);owner.complete(result);
                    switch(result.hit()){case FULL->full++;case EXCESS->excess++;case IGNORE->ignore++;}
                    out.writeInt(result.hit().ordinal());out.writeFloat(result.healthDamage());out.writeFloat(result.absorbed());
                    out.writeInt(effectBytes.size());out.write(effectBytes.toByteArray());
                }
                long end=body.vitals.health()<=0?0:shape==11?602:301;
                body.combat.tick(end,body.vitals.health()>0,p->packet(out,1,p));
                out.writeFloat(body.vitals.health());out.writeFloat(body.vitals.status().absorption());out.writeFloat(body.vitals.status().exhaustion());
                for(String stat:List.of("damage_taken","damage_absorbed","damage_resisted"))out.writeInt(body.stats.value("minecraft:custom","minecraft:"+stat));
                for(int i=0;i<ARMOR.size();i++){
                    var h=body.inv.inventory().worn(ARMOR.get(i));
                    out.writeInt(h==null?-1:((NumberValue)ScalarItemStacks.builtin().effective(h,Component.DAMAGE)).value());
                    out.writeInt(body.stats.value("minecraft:broken","minecraft:"+c.names.get(i)));
                }
                out.writeLong(body.random.nextLong());byte[] raw=bytes.toByteArray();
                String line=shape+"\t"+seed+"\t"+raw.length+"\t"+HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw));
                if(!rows.get(cases).equals(line)){
                    if(shape==5&&seed==333)System.err.println("native "+inspect+" candidate "+HexFormat.of().formatHex(raw));
                    throw new AssertionError(line+" != "+rows.get(cases));
                }
                body.cold(files,statsFiles);cases++;posts+=body.posts;total+=raw.length;
            }
            check(!StockDirectPlayerHurt.supports(motion(AT,Mode.SURVIVAL,true,0,OLD),motion(AT,Mode.SURVIVAL,true,0,OLD),0,Map.of()),
                    "unproved coincident player random remains fenced");
            sensor(assets,temp.resolve("world"),registry,listener);
            System.out.println(cases+" native direct victim profiles, "+full+" whole/"+excess+" excess/"+ignore+" ignored, "+posts+
                    " victim damage receipts, "+total+" exact native reduction/cooldown/packet/stat/RNG bytes, "+cases+" cold players/stats and exact physical sensor");
        }finally{try(var walk=Files.walk(temp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
