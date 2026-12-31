package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.*;
import calcite.game.MovementShapeCatalog;
import calcite.game.PlayDiggingBinding;
import calcite.game.ScheduledBlockTicks;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlaySoundPackets;
import calcite.wire.ScalarItemStacks;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.random.RandomGenerator;

/** Actual native closed dry partial-vein same-position spread, all partial masks. */
public final class StockPartialVeinCatalystTest {
    private static final String DIM="minecraft:overworld";
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,4,false);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final String[] FACES={"down","up","north","south","west","east"};
    private static final int CATALYST=stock("sculk_catalyst"),OBSIDIAN=stock("obsidian"),SCULK=stock("sculk");
    private record Cursor(BlockPos pos,int charge,int delay,int decay,int faces){}
    private record Ref(int state,Cursor cursor,long rng,List<String> trace,List<String> draws){}
    private record Control(BlockPos origin,BlockPos center,int state,CompoundTag row){}
    private static final Map<String,Ref> NATIVE=new LinkedHashMap<>();
    private static final Map<BlockPos,Integer> INITIAL=new LinkedHashMap<>(),MASKS=new LinkedHashMap<>();
    private static final Map<ChunkPos,List<CompoundTag>> ROWS=new LinkedHashMap<>();
    private static final List<Control> CONTROLS=new ArrayList<>();
    private static void check(boolean yes,String what){if(!yes)throw new AssertionError(what);}
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static int stock(String name){return R.blockStates().decode(new StringTag("minecraft:"+name));}
    private static int vein(int mask,boolean wet){
        var props=new LinkedHashMap<String,Tag>();for(int d=0;d<6;d++)props.put(FACES[d],new StringTag(Boolean.toString((mask&(1<<d))!=0)));
        props.put("waterlogged",new StringTag(Boolean.toString(wet)));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:sculk_vein"),"properties",new CompoundTag(props))));
    }
    private static BlockPos cell(int mask){int i=mask-1,group=i/16,at=i%16;return new BlockPos((group%2)*16+4+(at%2)*6,20+(at/4)*7,(group/2)*16+4+((at/2)%2)*6);}
    private static BlockPos origin(int mask){return cell(mask).offset(0,-3,0);}
    private static ChunkPos col(BlockPos p){return new ChunkPos(p.x()>>4,p.z()>>4);}
    private static CompoundTag saved(Cursor c){
        var fields=new LinkedHashMap<String,Tag>();fields.put("pos",new IntArrayTag(new int[]{c.pos.x(),c.pos.y(),c.pos.z()}));
        if(c.charge!=0)fields.put("charge",new IntTag(c.charge));if(c.delay!=0)fields.put("update_delay",new IntTag(c.delay));if(c.decay!=1)fields.put("decay_delay",new IntTag(c.decay));
        if(c.faces>=0){var faces=new ArrayList<Tag>();for(int i=0;i<6;i++)if((c.faces&(1<<i))!=0)faces.add(new StringTag(FACES[i]));fields.put("facings",new ListTag(faces.isEmpty()?0:8,faces));}
        return new CompoundTag(fields);
    }
    private static CompoundTag row(BlockPos p,Cursor... cursors){
        var fields=new LinkedHashMap<String,Tag>();fields.put("id",new StringTag("minecraft:sculk_catalyst"));fields.put("x",new IntTag(p.x()));fields.put("y",new IntTag(p.y()));fields.put("z",new IntTag(p.z()));
        var list=new ArrayList<Tag>();for(var c:cursors)if(c!=null)list.add(saved(c));fields.put("cursors",new ListTag(list.isEmpty()?0:10,list));return new CompoundTag(fields);
    }
    private static CompoundTag initial(int mask){return row(origin(mask),new Cursor(cell(mask),mask%3==0?1:20,0,1,mask));}
    private static void enclosure(BlockPos p,int state){
        INITIAL.put(p,state);for(int x=-1;x<=1;x++)for(int y=-1;y<=1;y++)for(int z=-1;z<=1;z++){
            int n=Math.abs(x)+Math.abs(y)+Math.abs(z);if(n==1||n==2)INITIAL.put(p.offset(x,y,z),OBSIDIAN);
        }
    }
    private static void control(BlockPos origin,BlockPos center,int state,int type){
        enclosure(center,state);INITIAL.put(origin,CATALYST);
        if(type==0)INITIAL.put(center.offset(1,0,0),0); // exposed
        if(type==1)INITIAL.put(center.offset(1,0,0),SCULK); // other sculk
        var cursor=new Cursor(center,20,0,1,1);var row=type==3?row(origin,cursor,cursor):row(origin,cursor);
        if(type==5){var fields=new LinkedHashMap<>(row.children());fields.put("opaque",new StringTag("unowned"));row=new CompoundTag(fields);}
        ROWS.computeIfAbsent(col(origin),ignored->new ArrayList<>()).add(row);CONTROLS.add(new Control(origin,center,state,row));
    }
    private static void plan(){
        for(int mask=1;mask<63;mask++){
            var p=cell(mask);var origin=origin(mask);enclosure(p,vein(mask,false));INITIAL.put(origin,CATALYST);MASKS.put(p,mask);
            ROWS.computeIfAbsent(col(origin),ignored->new ArrayList<>()).add(initial(mask));
        }
        control(new BlockPos(36,17,4),new BlockPos(36,20,4),vein(1,false),0);
        control(new BlockPos(42,17,4),new BlockPos(42,20,4),vein(1,false),1);
        control(new BlockPos(36,24,4),new BlockPos(36,27,4),vein(1,true),2);
        control(new BlockPos(42,24,4),new BlockPos(42,27,4),vein(1,false),3);
        control(new BlockPos(47,31,4),new BlockPos(48,34,4),vein(1,false),4);
        control(new BlockPos(36,31,4),new BlockPos(36,34,4),vein(1,false),5);
    }
    private static CompoundTag rowIn(ChunkNbtDocument doc,BlockPos pos){
        for(var raw:((ListTag)doc.tag().children().get("block_entities")).elements())if(raw instanceof CompoundTag row&&
                new IntTag(pos.x()).equals(row.children().get("x"))&&new IntTag(pos.y()).equals(row.children().get("y"))&&new IntTag(pos.z()).equals(row.children().get("z")))return row;
        throw new AssertionError("missing physical catalyst "+pos);
    }
    private static int cellIn(ChunkNbtDocument doc,BlockPos p){return doc.section(p.y()>>4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow().get(p.x()&15,p.y()&15,p.z()&15);}
    private static Ref ref(int turn,int mask){return NATIVE.get(turn+"/"+mask);}
    private static final class Columns implements TicketedStockChunks.Storage {
        final Path dir;final AtomicInteger activeTurn,atomic=new AtomicInteger();
        Columns(Path dir,AtomicInteger activeTurn){this.dir=dir;this.activeTurn=activeTurn;}
        Optional<ChunkNbtDocument> read(ChunkPos p)throws IOException{
            try(var file=AnvilRegionFile.openReadOnly(dir,p.regionX(),p.regionZ())){return ChunkNbtDocument.readFrom(file,p);}
            catch(NoSuchFileException missing){return Optional.empty();}
        }
        void write(ChunkNbtDocument doc)throws IOException{var p=doc.position();try(var file=AnvilRegionFile.open(dir,p.regionX(),p.regionZ(),true)){doc.writeTo(file,AnvilCompression.DEFLATE,1);}}
        public Optional<FreshStockLighting.Full> load(ChunkPos p)throws IOException{
            var doc=read(p).orElse(null);
            if(doc==null){doc=ChunkNbtDocument.createFull(p,BOUNDS.minY()>>4);
                for(int y=0;y<4;y++){
                    var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);final int section=y;
                    INITIAL.forEach((at,s)->{if(col(at).equals(p)&&at.y()>>4==section)palette.set(at.x()&15,at.y()&15,at.z()&15,s);});
                    doc=doc.withSection(ChunkSectionNbt.create(y).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette));
                }
                var fields=new LinkedHashMap<>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));if(ROWS.containsKey(p))fields.put("block_entities",new ListTag(10,new ArrayList<Tag>(ROWS.get(p))));
                doc=doc.withTag(new CompoundTag(fields));write(doc);
            }
            var loaded=SavedChunkFeed.decodeStock(doc,BOUNDS);return Optional.of(new FreshStockLighting.Full(loaded.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean permit)throws IOException{
            check(permit.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"actual physical before-image");
            for(int mask=1;mask<63;mask++)if(col(cell(mask)).equals(p)){
                var at=cell(mask);var origin=origin(mask);int old=cellIn(before,at),next=cellIn(after,at);
                var oldRow=rowIn(before,origin);var nextRow=rowIn(after,origin);
                if(old!=next||!oldRow.equals(nextRow)){
                    var ref=ref(activeTurn.get(),mask);check(ref!=null,"unexpected source save outside turn");
                    eq(next,ref.state);eq(nextRow,row(origin,ref.cursor));
                    if(ref.trace.stream().anyMatch(v->v.startsWith("W:"))&&old!=ref.state){check(old!=next,"cursor saved before face journal");atomic.incrementAndGet();}
                }
            }
            for(var c:CONTROLS){if(col(c.center).equals(p))eq(cellIn(after,c.center),c.state);if(col(c.origin).equals(p))eq(rowIn(after,c.origin),c.row);}
            write(after);
        }
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated g,AtomicBoolean ok){throw new AssertionError("unexpected generation");}
    }
    private static final class Immediate extends AbstractExecutorService{
        boolean stopped;public void execute(Runnable r){r.run();}public void shutdown(){stopped=true;}public List<Runnable> shutdownNow(){stopped=true;return List.of();}
        public boolean isShutdown(){return stopped;}public boolean isTerminated(){return stopped;}public boolean awaitTermination(long t,TimeUnit u){return stopped;}
    }
    private static void run()throws Exception{
        plan();var root=Files.createTempDirectory("stock-partial-vein-physical");var age=new AtomicLong();var activeTurn=new AtomicInteger();var disk=new Columns(root,activeTurn);
        var trace=new ArrayList<String>();var draws=new ArrayDeque<String>();var stock=new StockLevelRandom(9123);var totalDraws=new AtomicInteger();
        RandomGenerator rng=new RandomGenerator(){public long nextLong(){throw new AssertionError("unexpected random long");}
            public int nextInt(int bound){var actual=bound+":"+stock.nextInt(bound);eq(draws.poll(),actual);totalDraws.incrementAndGet();return Integer.parseInt(actual.substring(actual.indexOf(':')+1));}};
        var pubs=new LiveBlockPublications();var seeds=LiveBlockPublications.soundSeeds();int nWrites=0,nSounds=0,nEvents=0;
        var facts=StockFluidFacts.open(Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_PLAY_ASSETS"))).resolve("features.gz"));
        try{
            for(int pass=0;pass<2;pass++){
                var wref=new LivePlayWorld[1];var bref=new LiveBlockUpdates[1];var cref=new LiveCatalystCursors[1];
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),new TicketedStockSimulation.Hooks(){
                        public void block(ScheduledBlockTicks.Owned t){throw new AssertionError("unexpected block queue");}
                        public void fluid(ScheduledBlockTicks.Owned t){throw new AssertionError("unexpected fluid queue");}
                        public void blockEntities(Set<BlockPos.ChunkPos> cols)throws IOException{
                            for(var column:ROWS.keySet()){
                                var c=new BlockPos.ChunkPos(column.x(),column.z());check(cols.contains(c),"actually ticking column "+column);
                                cref[0].tick(Set.of(c));
                            }
                        }
                        public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long time)throws IOException{wref[0].saveTicks(p,q,time,TICKS);}
                    },age::get)){
                    var tickets=new ArrayList<TicketSavedData.Restored>();for(var c:ROWS.keySet())tickets.add(new TicketSavedData.Restored(c,new Ticket(Type.FORCED,31)));level.restoreTickets(tickets);
                    for(var c:level.fullDemand())TicketedStockReadinessTest.install(level,c);level.promoteWaitingBodies();level.settleBetweenTicks();
                    var world=new LivePlayWorld(level,false,edit->{
                        if(edit.block()!=null){var p=BlockPos.unpack(edit.block().packedPosition());var id=MASKS.get(p);check(id!=null,"unexpected terrain edit "+p);trace.add(id+"/W:"+edit.block().stateId()+":"+wref[0].updateFlags());}
                        bref[0].changed(edit,wref[0].updateFlags());
                    });wref[0]=world;world.bind(sim);
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),facts,new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("no drop");}public void event(BlockPos p,int k,int data){throw new AssertionError("no generic event");}
                        public void eventFrom(BlockPos p,int k,int data,int except){eq(k,3006);eq(except,-1);trace.add(MASKS.get(p)+"/E:"+data);pubs.levelEventFrom(DIM,p,k,data,except);}
                        public void sound(BlockPos p,String name){throw new AssertionError("no generic sound");}
                        public void stockSound(BlockPos p,String name,float volume,float pitch){eq(name,"minecraft:block.sculk.spread");eq(volume,1F);eq(pitch,1F);trace.add(MASKS.get(p)+"/S");pubs.stockBlockSound(DIM,p,name,volume,pitch,pubs.soundSeeds(DIM).getAsLong());}
                        public void blockChanged(BlockPos p){}
                    },rng,1,2,false,true,true);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;cref[0]=new LiveCatalystCursors(level,world,blocks,fluids);
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);check(pubs.drain().isEmpty(),"frozen turn");
                    if(pass==1)for(int mask=1;mask<63;mask++){eq(world.state(cell(mask)).orElseThrow(),ref(1,mask).state);eq(world.blockEntity(origin(mask)).orElseThrow(),row(origin(mask),ref(1,mask).cursor));}
                    for(int turn=pass==0?1:2;turn<=(pass==0?1:3);turn++){
                        activeTurn.set(turn);age.set(turn);trace.clear();var expected=new ArrayList<String>();var expectedEffects=new ArrayList<byte[]>();
                        for(int mask=1;mask<63;mask++){
                            var p=cell(mask);var expectedRef=ref(turn,mask);draws.addAll(expectedRef.draws);
                            for(var item:expectedRef.trace)if(!item.startsWith("N:")){
                                expected.add(mask+"/"+item);
                                if(item.startsWith("W:"))nWrites++;
                                else if(item.equals("S")){
                                    int id=ScalarItemStacks.builtin().stockSoundId("minecraft:block.sculk.spread");eq(id,988);
                                    expectedEffects.add(new PlaySoundPackets.At(new PlaySoundPackets.Registered(id),PlaySoundPackets.Source.BLOCKS,
                                            PlaySoundPackets.Position.fromBlocks(p.x()+.5,p.y()+.5,p.z()+.5),1,1,seeds.getAsLong()).encode());nSounds++;
                                }else if(item.startsWith("E:")){expectedEffects.add(PlayDiggingBinding.levelEvent(3006,p,Integer.parseInt(item.substring(2)),false));nEvents++;}
                            }
                        }
                        sim.tickAt(true,turn,0);eq(draws.size(),0);eq(stock.snapshot().seed(),ref(turn,62).rng);eq(trace,expected);
                        var effects=pubs.drain();eq(effects.size(),expectedEffects.size());for(int i=0;i<effects.size();i++)check(Arrays.equals(effects.get(i).body(),expectedEffects.get(i)),"ordered native effect body "+turn+"/"+i);
                        var read=new HashMap<ChunkPos,ChunkNbtDocument>();for(int mask=1;mask<63;mask++){
                            var p=cell(mask);var expectedRef=ref(turn,mask);var doc=read.get(col(p));if(doc==null){doc=disk.read(col(p)).orElseThrow();read.put(col(p),doc);}
                            eq(world.state(p).orElseThrow(),expectedRef.state);eq(world.blockEntity(origin(mask)).orElseThrow(),row(origin(mask),expectedRef.cursor));
                            eq(cellIn(doc,p),expectedRef.state);eq(rowIn(doc,origin(mask)),row(origin(mask),expectedRef.cursor));
                        }
                        for(var control:CONTROLS){eq(world.state(control.center).orElseThrow(),control.state);eq(world.blockEntity(control.origin).orElseThrow(),control.row);}
                    }
                }
            }
            eq(disk.atomic.get(),68);eq(nWrites,186);eq(nSounds,68);eq(nEvents,184);eq(totalDraws.get(),2778);
            for(int mask=1;mask<63;mask++){var doc=disk.read(col(cell(mask))).orElseThrow();eq(cellIn(doc,cell(mask)),ref(3,mask).state);eq(rowIn(doc,origin(mask)),row(origin(mask),ref(3,mask).cursor));}
            System.out.println("62 initial partial masks, 186 native turns, 186 ordered flag-2 writes / 68 atomic physical journals, 2,778 bounded draws, 68 sound and 184 cursor event bodies, actual cold MCA, 6 refused source controls");
        }finally{try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
    public static void main(String[] args)throws Exception{
        Path source=Path.of(args.length>0?args[0]:"java/src/test/resources/calcite/runtime/stock-partial-vein-native.tsv");
        for(String line:Files.readAllLines(source)){
            var r=line.split("[|]",-1);if(r[0].equals("facts")){eq(Integer.parseInt(r[1]),OBSIDIAN);eq(Integer.parseInt(r[2]),vein(63,false));continue;}
            eq(r[0],"turn");Cursor cursor=null;if(!r[4].equals("-")){
                var c=Arrays.stream(r[4].split(":" )).mapToInt(Integer::parseInt).toArray();cursor=new Cursor(new BlockPos(c[0],c[1],c[2]),c[3],c[4],c[5],c[6]);
            }
            NATIVE.put(r[1]+"/"+r[2],new Ref(Integer.parseInt(r[3]),cursor,Long.parseLong(r[5]),r[6].isEmpty()?List.of():List.of(r[6].split(",")),r[7].isEmpty()?List.of():List.of(r[7].split(","))));
        }
        eq(NATIVE.size(),186);run();
    }
}
