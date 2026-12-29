package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import static calcite.runtime.StockSavedSlimeOwnerTest.eq;
import static calcite.runtime.StockSavedSlimeOwnerTest.vec;
import static calcite.runtime.StockAnimalStepOwnerTest.*;

/** CAL-3051: real dying-body climb clamp, native empty inside, and vertical movement emission. */
public final class StockCorpseClimbOwnerTest {
    private static final ChunkPos C=new ChunkPos(0,0);
    private static final UUID ID=new UUID(3051,65);
    private static final BlockPos SENSOR=new BlockPos(10,73,15);
    private static final int VINE=REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:vine"),
            "properties",new CompoundTag(Map.of("north",new StringTag("true"))))));
    private static final class ClimbStore implements TicketedStockChunks.Storage{
        final Path dir;final String control;
        ClimbStore(Path dir,String control)throws IOException{this.dir=Files.createDirectories(dir);this.control=control;}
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
                    int stone=REG.blockStates().decode(new StringTag("minecraft:stone"));
                    for(int sy=4;sy<=5;sy++){
                        var cells=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
                        for(int y=65;y<90;y++)if(y>>4==sy){
                            cells.set(8,y&15,7,stone);cells.set(8,y&15,8,VINE);
                        }
                        if(sy==4){
                            cells.set(SENSOR.x(),SENSOR.y()&15,SENSOR.z(),sensor("inactive",0));
                            if(control.equals("water"))cells.set(9,73&15,9,REG.blockStates().decode(new StringTag("minecraft:water")));
                        }
                        doc=doc.withSection(ChunkSectionNbt.create(sy).withPalette(cells.kind(),REG.blockStates(),cells));
                    }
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
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated g,AtomicBoolean permit){throw new AssertionError("generation");}
    }
    private static void run(String species,int route,boolean silent,String control,List<String[]> expected)throws Exception{
        var root=Files.createTempDirectory("stock-corpse-climb");var age=new AtomicLong();
        var posts=new ArrayList<LiveItemPhysics.GroundLanding>();var sounds=new ArrayList<ResidentIdleAmbient.Sound>();
        var ref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];
        Vec3 start=new Vec3(8.5,72.5,8.5),motion=new Vec3(0,route<2?-.45:route<4?.5:-.0029,0);
        boolean noGravity=route==1||route==3, noAi=route==4,readmitted=false;
        var from=C;
        try{
            var disk=new ItemEntityAnvil(root.resolve("entities"));
            var n=new LinkedHashMap<String,Tag>();n.put("id",new StringTag("minecraft:"+species));n.put("UUID",LiveItemEntities.uuidTag(ID));
            n.put("Pos",vec(start));n.put("Motion",vec(motion));n.put("fall_distance",new DoubleTag(4.25));n.put("Health",new FloatTag(0));
            n.put("OnGround",new ByteTag((byte)0));if(noGravity)n.put("NoGravity",new ByteTag((byte)1));if(noAi)n.put("NoAI",new ByteTag((byte)1));if(silent)n.put("Silent",new ByteTag((byte)1));n.put("DeathTime",new ShortTag((short)2));
            disk.initializeIfAbsent(from,List.of(new CompoundTag(n)),0,()->{});
            var store=new ClimbStore(root.resolve("region"),control);
            CompoundTag last=null;Vec3 end=null;
            for(boolean cold:List.of(false,true)){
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
                    var shapes=MovementShapeCatalog.builtin();var play=new LivePlayWorld(level,false,e->{if(e.block()!=null)ref[0].changed(e,wref[0].updateFlags());});wref[0]=play;play.bind(sim);
                    var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int count){throw new AssertionError();}
                        public void event(BlockPos p,int id,int data){}public void sound(BlockPos p,String name){}public void blockChanged(BlockPos p){}
                    },new Random(0),1,2,false,true,true);
                    var blocks=new LiveBlockUpdates(play,name->REG.blockStates().decode(new StringTag(name)),fluids,512);ref[0]=blocks;
                    var vibrations=new LiveSavedVibrations(level,play,blocks);vibrations.feedback((fromAt,sensor,delay)->{eq(sensor,SENSOR);return true;});
                    var physics=new LiveItemPhysics(level,shapes,-64,320,play,()->true,()->false);
                    physics.residentFluids(new LiveFluidCurrents(play,fluids));
                    physics.nativeSlimeReceiver(vibrations::stockSlimeReceiver);
                    physics.nativeGroundPosts(event->{
                        int tick=(int)age.get();var row=expected.get(tick-1);eq(row[10],"1");
                        eq(event.source(),ID);eq(event.event(),"minecraft:step");eq(event.supportState(),VINE);
                        eq(event.feet(),new Vec3(8.5,Double.longBitsToDouble(Long.parseUnsignedLong(row[4])),8.5));
                        var want=Arrays.stream(row).skip(14).map(Long::parseLong).toList();var before=level.residentReadSlots();eq(before,want);
                        posts.add(event);vibrations.postBodyGround(event);eq(level.residentReadSlots(),before);
                    });
                    var entities=new LiveItemEntities(physics,new ItemEntityAnvil(root.resolve("entities")),new AtomicInteger()::incrementAndGet,UUID::randomUUID);
                    entities.bindNativeSavedConstructorReservations(new StockConstructorReservations(new RegionCounters.Seeds(155L,0),0));
                    entities.bindResidentIdleAmbient(sounds::add);
                    for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)entities.activate(new ChunkPos(x,z));
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    if(cold){
                        var live=entities.mobViews().getFirst();eq(live.position(),end);eq(vec(live.velocity()),last.children().get("Motion"));eq(live.health(),0F);
                        readmitted=true;continue;
                    }
                    var rng=entities.bodyRandomState(ID);int emitted=0;
                    for(int tick=1;tick<=(control.isEmpty()?16:1);tick++){
                        age.set(tick);vibrations.tick(Set.of(SENSOR.chunk()));
                        level.clearResidentReadSlots();entities.tick(List.of(C),tick,2);entities.flush(tick,()->{});
                        var row=expected.get(tick-1);var live=entities.mobViews().getFirst();var pos=live.position();var v=live.velocity();
                        var col=ChunkPos.containing(pos.x(),pos.z());var saved=disk.read(col).entities().getFirst();last=saved;end=pos;
                        if(!control.isEmpty()){eq(pos,start);eq(v,motion);eq(saved.children().get("fall_distance"),new DoubleTag(4.25));eq(posts.size(),0);continue;}
                        double[] vals={pos.x(),pos.y(),pos.z(),v.x(),v.y(),v.z(),((DoubleTag)saved.children().get("fall_distance")).value()};
                        for(int i=0;i<vals.length;i++)eq(Double.doubleToRawLongBits(vals[i]),Long.parseUnsignedLong(row[3+i]));
                        eq(saved.children().get("Pos"),vec(pos));eq(saved.children().get("Motion"),vec(v));eq(saved.children().get("DeathTime"),new ShortTag((short)(2+tick)));
                        eq(live.ground(),false);eq(live.health(),0F);eq(entities.bodyRandomState(ID),rng);
                        if(!col.equals(from))eq(disk.read(from).entities().isEmpty(),true);
                        if(row[10].equals("1")){
                            emitted++;if(!silent){
                                eq(sounds.size(),emitted);var sound=sounds.getLast();eq(sound.kind().name(),"minecraft:"+row[11]);eq(Float.floatToRawIntBits(sound.kind().volume()),Integer.parseUnsignedInt(row[12]));
                                eq(Float.floatToRawIntBits(sound.pitch()),Integer.parseUnsignedInt(row[13]));eq(sound.at(),pos);
                            }
                        }
                        eq(posts.size(),emitted);eq(sounds.size(),silent?0:emitted);
                    }
                    if(emitted>0){
                        for(int tick=17;tick<=25;tick++){age.set(tick);vibrations.tick(Set.of(SENSOR.chunk()));}
                        eq(play.blockEntity(SENSOR).orElseThrow().children().get("last_vibration_frequency"),new IntTag(1));
                    }
                }
            }
            eq(readmitted,true);
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
    public static void main(String[] args)throws Exception{
        List<String[]> rows;try(var in=Objects.requireNonNull(StockCorpseClimbOwnerTest.class.getResourceAsStream("stock-corpse-climb-source.tsv"))){
            rows=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().map(s->s.split(" ")).toList();
        }
        for(String species:List.of("cow","pig","sheep","mooshroom"))for(int route=0;route<5;route++){
            final int r=route;var selected=rows.stream().filter(v->v[0].equals(species)&&v[1].equals(""+r)).toList();eq(selected.size(),16);
            run(species,r,species.equals("sheep"),"",selected);
        }
        run("pig",0,false,"water",rows.stream().filter(v->v[0].equals("pig")&&v[1].equals("0")).toList());
        System.out.println("20 native retained vine climbs (320 frames), STEP sounds and exact source/cache, physical receiver and cold body readmission, NoAI no clamp, adjacent water refused");
    }
}
