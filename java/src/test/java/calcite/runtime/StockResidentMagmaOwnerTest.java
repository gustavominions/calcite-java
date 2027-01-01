package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import static calcite.runtime.StockAnimalStepOwnerTest.*;
import static calcite.runtime.StockSavedSlimeOwnerTest.eq;
import static calcite.runtime.StockSavedSlimeOwnerTest.vec;

/** Actual native grounded living hot_floor, hurt cooldown and source-bearing receiver. */
public final class StockResidentMagmaOwnerTest {
    private static final ChunkPos C=new ChunkPos(0,0);
    private static final UUID ID=new UUID(3051,70);
    private static final BlockPos SENSOR=new BlockPos(10,64,15);
    private static final Vec3 MOTION=new Vec3(.012,-.022,.006);
    private static Vec3 position(int side){return new Vec3(side==0?8.58:side==1?8.42:8.5,64.0,side==2?8.58:side==3?8.42:8.5);}
    private static int state(String name){return REG.blockStates().decode(new StringTag("minecraft:"+name));}
    private static final class Columns implements TicketedStockChunks.Storage{
        final Path dir;final int side;final String control;
        Columns(Path dir,int side,String control)throws IOException{this.dir=Files.createDirectories(dir);this.side=side;this.control=control;}
        Optional<ChunkNbtDocument> read(ChunkPos p)throws IOException{
            try(var region=AnvilRegionFile.openReadOnly(dir,p.regionX(),p.regionZ())){return ChunkNbtDocument.readFrom(region,p);}
            catch(NoSuchFileException e){return Optional.empty();}
        }
        void write(ChunkNbtDocument doc)throws IOException{
            var p=doc.position();try(var f=AnvilRegionFile.open(dir,p.regionX(),p.regionZ(),true)){doc.writeTo(f,AnvilCompression.DEFLATE,1);}
        }
        public Optional<FreshStockLighting.Full> load(ChunkPos p)throws IOException{
            var doc=read(p).orElse(null);
            if(doc==null){
                doc=ChunkNbtDocument.createFull(p,-4);
                if(p.equals(C)){
                    var sand=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
                    var cells=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
                    for(int x=0;x<16;x++)for(int z=0;z<16;z++)sand.set(x,15,z,state(control.equals("stone")?"stone":"magma_block"));
                    cells.set(SENSOR.x(),0,SENSOR.z(),sensor("inactive",0));
                    if(control.equals("mixed"))cells.set(10,1,8,state("water"));
                    doc=doc.withSection(ChunkSectionNbt.create(3).withPalette(sand.kind(),REG.blockStates(),sand))
                            .withSection(ChunkSectionNbt.create(4).withPalette(cells.kind(),REG.blockStates(),cells));
                    var f=new LinkedHashMap<>(doc.tag().children());
                    f.put("block_entities",new ListTag(10,List.of(new CompoundTag(Map.of("id",new StringTag("minecraft:sculk_sensor"),
                        "x",new IntTag(SENSOR.x()),"y",new IntTag(SENSOR.y()),"z",new IntTag(SENSOR.z()),"listener",EMPTY,"last_vibration_frequency",new IntTag(0))))));
                    doc=doc.withTag(new CompoundTag(f));
                }
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            var decoded=SavedChunkFeed.decodeStock(doc,BOUNDS);
            return Optional.of(new FreshStockLighting.Full(decoded.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean permitted)throws IOException{
            if(!permitted.get()||!Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()))throw new AssertionError("stale terrain");
            write(after);
        }
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated g,AtomicBoolean permit){throw new AssertionError("unrequested generation");}
    }
    private static int cooldown(LiveItemEntities entities)throws Exception{
        var field=LiveItemEntities.class.getDeclaredField("mobs");field.setAccessible(true);var owner=field.get(entities);
        var rows=LiveResidentMobs.class.getDeclaredField("mobs");rows.setAccessible(true);var mob=((Map<?,?>)rows.get(owner)).get(ID);
        var time=mob.getClass().getDeclaredField("damageCooldown");time.setAccessible(true);return time.getInt(mob);
    }
    private static void verify(LiveItemEntities owner,ItemEntityAnvil disk,String[] row,int hits,int side)throws Exception{
        var live=owner.mobViews().getFirst();eq(live.uuid(),ID);eq(live.position(),position(side));eq(live.ground(),true);
        var saved=disk.read(C).entities().getFirst().children();var v=live.velocity();
        double[] vals={v.x(),v.y(),v.z(),((DoubleTag)saved.get("fall_distance")).value()};
        for(int i=0;i<vals.length;i++)eq(Double.doubleToRawLongBits(vals[i]),Long.parseUnsignedLong(row[4+i]));
        eq(Float.floatToRawIntBits(live.health()),Integer.parseUnsignedInt(row[8]));eq(saved.get("HurtTime"),new ShortTag(Short.parseShort(row[9])));
        eq(cooldown(owner),Integer.parseInt(row[10]));eq(owner.bodyRandomState(ID).orElseThrow().seed(),Long.parseLong(row[11]));
        eq(live.hurtSequence(),(long)hits);eq(saved.get("Pos"),vec(live.position()));eq(saved.get("Motion"),vec(v));eq(live.air(),300);
    }
    private static void run(String species,int side,boolean silent,String control,List<String[]> expected)throws Exception{
        var root=Files.createTempDirectory("stock-living-magma");var age=new AtomicLong();
        var ref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];
        var input=new LinkedHashMap<String,Tag>();
        Vec3 at=control.equals("overlap")?new Vec3(8.7,64.0,8.5):position(side);
        input.put("id",new StringTag("minecraft:"+species));input.put("UUID",LiveItemEntities.uuidTag(ID));
        input.put("Pos",vec(at));input.put("Motion",vec(MOTION));input.put("fall_distance",new DoubleTag(0));
        input.put("Health",new FloatTag(species.equals("sheep")?8F:10F));input.put("Air",new ShortTag((short)300));
        input.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        input.put("OnGround",new ByteTag((byte)1));input.put("NoAI",new ByteTag((byte)1));input.put("NoGravity",new ByteTag((byte)1));
        input.put("PersistenceRequired",new ByteTag((byte)1));input.put("Age",new IntTag(0));
        if(silent)input.put("Silent",new ByteTag((byte)1));if(control.equals("invulnerable"))input.put("Invulnerable",new ByteTag((byte)1));
        var roots=new ArrayList<CompoundTag>();roots.add(new CompoundTag(input));
        if(control.equals("overlap")){
            var other=new LinkedHashMap<String,Tag>(input);other.put("UUID",LiveItemEntities.uuidTag(new UUID(3051,71)));
            roots.add(new CompoundTag(other));
        }
        var disk=new ItemEntityAnvil(root.resolve("entities"));disk.initializeIfAbsent(C,roots,0,()->{});
        var store=new Columns(root.resolve("region"),side,control);
        try{
            for(int seg=0;seg<(control.isEmpty()?2:1);seg++){
                disk=new ItemEntityAnvil(root.resolve("entities"));
                var sounds=new ArrayList<ResidentIdleAmbient.Sound>();var posts=new AtomicInteger();
                try(var level=new TicketedStockLevel(2,1,store,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                            new TicketedStockSimulation.Hooks(){
                                public void block(ScheduledBlockTicks.Owned b){ref[0].tick(b.tick().kind(),b.tick().position());}
                                public void fluid(ScheduledBlockTicks.Owned b){throw new AssertionError();}
                                public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long tick)throws IOException{wref[0].saveTicks(p,q,tick,TICKS);}
                            },age::get)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(C,new ChunkTickets.Ticket(ChunkTickets.Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var shapes=MovementShapeCatalog.builtin();
                    var play=new LivePlayWorld(level,false,e->{if(e.block()!=null)ref[0].changed(e,wref[0].updateFlags());});wref[0]=play;play.bind(sim);
                    var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int count){throw new AssertionError();}
                        public void event(BlockPos p,int id,int data){}public void sound(BlockPos p,String key){}public void blockChanged(BlockPos p){}
                    },new Random(0),1,2,false,true,true);
                    var blocks=new LiveBlockUpdates(play,n->REG.blockStates().decode(new StringTag(n)),fluids,512);ref[0]=blocks;
                    var vibrations=new LiveSavedVibrations(level,play,blocks);vibrations.feedback((from,sensor,delay)->{eq(sensor,SENSOR);return true;});
                    var physics=new LiveItemPhysics(level,shapes,-64,320,play,()->true,()->false);
                    physics.residentFluids(new LiveFluidCurrents(play,fluids));physics.nativeSlimeReceiver(vibrations::stockSlimeReceiver);
                    physics.nativeResidentDamagePosts(event->{
                        eq(control,"");eq(event.source(),ID);eq(event.feet(),at);
                        var row=expected.get((int)age.get()-1);eq(row[12],"1");
                        var nativeSlots=Arrays.stream(row).skip(silent?13:16).map(Long::parseLong).toList();
                        var before=level.residentReadSlots();eq(before,nativeSlots);vibrations.postResidentDamage(event);eq(level.residentReadSlots(),before);
                        posts.incrementAndGet();
                    });
                    var entities=new LiveItemEntities(physics,disk,new AtomicInteger()::incrementAndGet,UUID::randomUUID);
                    entities.bindNativeSavedConstructorReservations(new StockConstructorReservations(new RegionCounters.Seeds(3051L,0),0));
                    entities.bindResidentIdleAmbient(sounds::add);
                    for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)entities.activate(new ChunkPos(x,z));
                    vibrations.productionArrowSources(entities,Set.of());
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    int hits=0;
                    for(int tick=seg*12+1;tick<=(control.isEmpty()?seg*12+12:1);tick++){
                        age.set(tick);vibrations.tick(Set.of(SENSOR.chunk()));level.clearResidentReadSlots();entities.tick(List.of(C),tick,2);entities.flush(tick,()->{});
                        if(!control.isEmpty()){
                            eq(posts.get(),0);eq(entities.mobViews().getFirst().health(),species.equals("sheep")?8F:10F);
                            continue;
                        }
                        var row=expected.get(tick-1);if(row[12].equals("1")){
                            hits++;
                            if(!silent){
                                eq(sounds.size(),hits);var sound=sounds.getLast();eq(sound.kind().name(),"minecraft:"+row[13]);
                                eq(Float.floatToRawIntBits(sound.kind().volume()),Integer.parseUnsignedInt(row[14]));
                                eq(Float.floatToRawIntBits(sound.pitch()),Integer.parseUnsignedInt(row[15]));eq(sound.at(),at);
                            }
                        }
                        eq(posts.get(),hits);eq(sounds.size(),silent?0:hits);verify(entities,disk,row,hits,side);
                    }
                    if(control.isEmpty()){
                        eq(hits,2);eq(play.blockEntity(SENSOR).orElseThrow().children().get("last_vibration_frequency"),new IntTag(7));
                        var saved=store.read(C).orElseThrow().tag().children().get("block_entities");
                        eq(((CompoundTag)((ListTag)saved).elements().getFirst()).children().get("listener"),
                            play.blockEntity(SENSOR).orElseThrow().children().get("listener"));
                    }
                }
            }
        }finally{try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
    public static void main(String[] args)throws Exception{
        List<String[]> rows;
        try(var in=args.length>0?Files.newInputStream(Path.of(args[0])):Objects.requireNonNull(StockResidentMagmaOwnerTest.class.getResourceAsStream("stock-resident-magma-source.tsv"))){
            rows=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().map(s->s.split(" ")).toList();
        }
        for(String species:List.of("cow","pig","sheep","mooshroom"))for(int side=0;side<4;side++)for(boolean silent:List.of(false,true)){
            final int s=side;var selected=rows.stream().filter(v->v[0].equals(species)&&v[1].equals(""+s)&&v[2].equals(""+silent)).toList();eq(selected.size(),24);
            run(species,s,silent,"",selected);
        }
        for(String control:List.of("mixed","overlap","invulnerable","stone"))run("cow",0,false,control,List.of());
        System.out.println("32 real grounded magma routes, 768 native motion/health/cooldown/RNG frames, 128 source-bearing damage posts and 32 cold physical reopens; actual freq7 sensor, Silent and refusal controls");
    }
}
