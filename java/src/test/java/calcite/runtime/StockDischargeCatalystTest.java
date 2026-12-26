package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.MovementShapeCatalog;
import calcite.game.ScheduledBlockTicks.Saved;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayBlockActionPackets;
import calcite.world.*;
import java.io.IOException;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.random.RandomGenerator;

public final class StockDischargeCatalystTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final BlockPos A=new BlockPos(5,6,5),B=new BlockPos(1,6,1),C=new BlockPos(1,6,12),D=new BlockPos(15,6,7),E=new BlockPos(1,6,7);
    private static final BlockPos MOVE=new BlockPos(8,6,8),EXPIRE=new BlockPos(3,6,3),REMOVE=new BlockPos(3,6,11),
            ONE=new BlockPos(12,6,3),TWO=new BlockPos(12,6,12),CROSS=new BlockPos(17,6,8);
    private static final BlockPos DEST=new BlockPos(9,6,8);
    private static final String DIM="minecraft:overworld";
    private static final String[] FACES={"down","up","north","south","west","east"};
    private static int state(String id,String... kv){
        var props=new HashMap<String,Tag>();for(int i=0;i<kv.length;i+=2)props.put(kv[i],new StringTag(kv[i+1]));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+id),"properties",new CompoundTag(props))));
    }
    private static int catalyst(boolean b){return state("sculk_catalyst","bloom",""+b);}
    private static final int KIND=state("sculk_catalyst");
    private static int vein(int mask){
        if(mask==0)return 0;
        var props=new LinkedHashMap<String,Tag>();
        for(int i=0;i<6;i++)props.put(FACES[i],new StringTag(Boolean.toString((mask&(1<<i))!=0)));
        props.put("waterlogged",new StringTag("false"));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:sculk_vein"),
                "properties",new CompoundTag(props))));
    }
    private static final int FULL=vein(63),MOVED=vein(27),EXPIRED=vein(47);
    private static final Map<BlockPos,Integer> INITIAL=geometry();
    private static Map<BlockPos,Integer> geometry(){
        var blocks=new HashMap<BlockPos,Integer>();int obsidian=state("obsidian"),sculk=state("sculk");
        var cavities=List.of(MOVE,EXPIRE,REMOVE,ONE,TWO,CROSS);
        for(var p:cavities)for(int x=-1;x<=1;x++)for(int y=-1;y<=1;y++)for(int z=-1;z<=1;z++){
            int n=Math.abs(x)+Math.abs(y)+Math.abs(z);if(n==1||n==2)blocks.put(p.offset(x,y,z),obsidian);
        }
        for(var p:cavities)blocks.put(p,FULL);
        for(var p:List.of(MOVE.offset(1,0,0),MOVE.offset(0,0,-1),MOVE.offset(1,0,-1),EXPIRE.offset(-1,0,0),
                ONE.offset(1,0,0),TWO.offset(1,0,0),CROSS.offset(1,0,0)))blocks.put(p,sculk);
        for(var p:List.of(REMOVE.offset(1,0,0),REMOVE.offset(-1,0,0),REMOVE.offset(0,1,0),REMOVE.offset(0,-1,0),
                REMOVE.offset(0,0,1),REMOVE.offset(0,0,-1)))blocks.put(p,sculk);
        blocks.put(A,catalyst(true));blocks.put(B,catalyst(false));blocks.put(C,catalyst(false));blocks.put(D,catalyst(false));blocks.put(E,catalyst(false));return blocks;
    }
    private record Cursor(BlockPos p,int charge,int delay,int decay,int faces){}
    private record Heard(BlockPos p,int data,boolean sound){}
    private record Draw(int bound,int result){}
    private record Turn(List<Cursor> rows,List<Draw> draws,List<Heard> events){}
    private record Fixture(List<Turn> turns){}
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static CompoundTag saved(Cursor c){
        var fields=new LinkedHashMap<String,Tag>();fields.put("pos",new IntArrayTag(new int[]{c.p.x(),c.p.y(),c.p.z()}));
        if(c.charge!=0)fields.put("charge",new IntTag(c.charge));if(c.delay!=0)fields.put("update_delay",new IntTag(c.delay));
        if(c.decay!=1)fields.put("decay_delay",new IntTag(c.decay));
        if(c.faces>=0){var names=new ArrayList<Tag>();for(int i=0;i<6;i++)if((c.faces&(1<<i))!=0)names.add(new StringTag(FACES[i]));fields.put("facings",new ListTag(names.isEmpty()?0:8,names));}
        return new CompoundTag(fields);
    }
    private static ListTag list(List<Cursor> cursors){return new ListTag(cursors.isEmpty()?0:10,cursors.stream().map(c->(Tag)saved(c)).toList());}
    private static CompoundTag row(BlockPos pos,ListTag cursors){
        return new CompoundTag(Map.of("id",new StringTag("minecraft:sculk_catalyst"),"x",new IntTag(pos.x()),
                "y",new IntTag(pos.y()),"z",new IntTag(pos.z()),"cursors",cursors));
    }
    private static Cursor cursor(String[] parts){
        return new Cursor(new BlockPos(Integer.parseInt(parts[1]),Integer.parseInt(parts[2]),Integer.parseInt(parts[3])),
                Integer.parseInt(parts[4]),Integer.parseInt(parts[5]),Integer.parseInt(parts[6]),Integer.parseInt(parts[7]));
    }
    private static Fixture fixture()throws IOException{
        var turns=new ArrayList<Turn>();Turn turn=null;
        var resource=StockDischargeCatalystTest.class.getResourceAsStream("stock-discharge-catalyst.tsv");
        try(var reader=new BufferedReader(new InputStreamReader(Objects.requireNonNull(resource),java.nio.charset.StandardCharsets.US_ASCII))){
            for(String line;(line=reader.readLine())!=null;){
                var p=line.split(" ");
                switch(p[0]){
                    case "solid" -> check(R.blockTypeId("minecraft:"+p[1])==Integer.parseInt(p[2])&&state(p[1])==Integer.parseInt(p[3]),"pinned native solid state");
                    case "tag" -> check(Integer.parseInt(p[1])==52,"pinned replaceable tag excludes obsidian");
                    case "state" -> check(vein(Integer.parseInt(p[1]))==Integer.parseInt(p[2]),"pinned dry vein mask");

                    case "turn","guard" -> {turn=new Turn(new ArrayList<>(),new ArrayList<>(),new ArrayList<>());turns.add(turn);}
                    case "row" -> turn.rows.add(cursor(p));
                    case "draw" -> turn.draws.add(new Draw(Integer.parseInt(p[1]),Integer.parseInt(p[2])));
                    case "event" -> turn.events.add(new Heard(new BlockPos(Integer.parseInt(p[1]),Integer.parseInt(p[2]),Integer.parseInt(p[3])),Integer.parseInt(p[4]),false));
                    case "sound" -> turn.events.add(new Heard(new BlockPos(Integer.parseInt(p[1]),Integer.parseInt(p[2]),Integer.parseInt(p[3])),0,true));
                    default -> throw new AssertionError(line);
                }
            }
        }
        check(turns.size()==3,"source fixture");
        return new Fixture(turns);
    }
    private static final CompoundTag START_A=row(A,list(List.of(new Cursor(MOVE,20,0,1,63))));
    private static final CompoundTag START_B=row(B,list(List.of(new Cursor(EXPIRE,1,0,1,63))));
    private static final CompoundTag START_C=row(C,list(List.of(new Cursor(REMOVE,1,0,1,63))));
    private static final CompoundTag AFTER_A=row(A,list(List.of(new Cursor(DEST,10,1,1,0))));
    private static final CompoundTag AFTER_B=row(B,list(List.of())),AFTER_C=row(C,list(List.of()));
    private static final CompoundTag MULTIPLE=row(D,list(List.of(new Cursor(ONE,7,0,1,63),new Cursor(TWO,7,0,1,63))));
    private static final CompoundTag FOREIGN=row(E,list(List.of(new Cursor(CROSS,8,0,1,63))));
    private static final ListTag START=new ListTag(10,List.of(START_A,START_B,START_C,MULTIPLE,FOREIGN));
    private static ListTag rows(CompoundTag first){return new ListTag(10,List.of(first,AFTER_B,AFTER_C,MULTIPLE,FOREIGN));}
    // Independent native ClientboundLevelEvent field encoding (779 id 48).
    private static byte[] wire(Heard e)throws IOException{
        var bytes=new ByteArrayOutputStream();var out=new DataOutputStream(bytes);var p=e.p();
        check(!e.sound(),"no native spread sound");
        out.writeByte(48);out.writeInt(3006);
        out.writeLong(((p.x()&0x3ffffffL)<<38)|((p.z()&0x3ffffffL)<<12)|(p.y()&0xfffL));
        out.writeInt(e.data());out.writeBoolean(false);return bytes.toByteArray();
    }
    public static void main(String[] args)throws Exception{
        var fixture=fixture();var root=Files.createTempDirectory("stock-discharge-catalyst");var disk=new Columns(root);
        var age=new AtomicLong();var pubs=new LiveBlockPublications();
        var editFlags=new ArrayList<Integer>();var edits=new ArrayList<BlockPos>();var expected=new ArrayDeque<Draw>();var nDraws=new AtomicInteger();
        RandomGenerator random=new RandomGenerator(){
            public long nextLong(){throw new AssertionError("no long draw");}
            public int nextInt(int bound){
                var d=expected.poll();check(d!=null&&d.bound==bound,"exact source bound "+bound+" "+d);nDraws.incrementAndGet();return d.result;
            }
            public float nextFloat(){throw new AssertionError("no pitch draw");}
        };
        try{
            int done=0;
            for(int pass=0;pass<2;pass++){
                var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];var sref=new LiveStockStations[1];var cref=new LiveCatalystCursors[1];
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                            new TicketedStockSimulation.Hooks(){
                                public void block(calcite.game.ScheduledBlockTicks.Owned t){bref[0].tick(t.tick().kind(),t.tick().position());}
                                public void fluid(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError("dry fixture");}
                                public void blockEntities(Set<BlockPos.ChunkPos> cols)throws IOException{sref[0].tick(cols,null,cref[0]);}
                                public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                            },age::get)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var world=new LivePlayWorld(level,false,e->{
                        if(e.block()==null)return;
                        var p=BlockPos.unpack(e.block().packedPosition());edits.add(p);editFlags.add(wref[0].updateFlags());
                        bref[0].changed(e,wref[0].updateFlags());
                    });wref[0]=world;world.bind(sim);
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("no drops");}
                        public void event(BlockPos p,int id,int data){throw new AssertionError("generic event");}
                        public void eventFrom(BlockPos p,int id,int data,int except){pubs.levelEventFrom(DIM,p,id,data,except);}
                        public void sound(BlockPos p,String id){throw new AssertionError("no spread sound");}
                        public void blockChanged(BlockPos p){throw new AssertionError("unexpected event");}
                    },random,1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                    cref[0]=new LiveCatalystCursors(level,world,blocks,fluids);sref[0]=new LiveStockStations(world,level,blocks,null);
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    check(level.blocksTicking(CENTER)&&world.state(CROSS).orElseThrow()==FULL,"held foreign full vein");
                    check(world.state(MOVE).orElseThrow()==(done==0?FULL:MOVED)&&world.blockEntity(A).orElseThrow().equals(done==0?START_A:AFTER_A),"physical before turn");
                    check(pubs.drain().isEmpty()&&expected.isEmpty(),"frozen unchanged");
                    while(done<(pass==0?1:3)){
                        var turn=fixture.turns.get(done);expected.addAll(turn.draws);int before=nDraws.get();
                        age.set(++done);sim.tickAt(true,age.get(),0);
                        check(expected.isEmpty()&&nDraws.get()-before==turn.draws.size(),"exact source draws, unsupported turn silent");
                        check(world.blockEntity(A).orElseThrow().equals(row(A,list(turn.rows))),"moving cursor rows "+done);
                        check(world.blockEntity(B).orElseThrow().equals(AFTER_B)&&world.blockEntity(C).orElseThrow().equals(AFTER_C),"expired cursors cleared");
                        check(world.blockEntity(D).orElseThrow().equals(MULTIPLE)&&world.blockEntity(E).orElseThrow().equals(FOREIGN),"multiple and foreign rows untouched");
                        check(world.state(MOVE).orElseThrow()==MOVED&&world.state(EXPIRE).orElseThrow()==EXPIRED&&world.state(REMOVE).orElseThrow()==0,"exact discharge masks and removal");
                        for(var p:List.of(ONE,TWO,CROSS))check(world.state(p).orElseThrow()==FULL,"refused veins intact");
                        var packets=pubs.drain();check(packets.size()==turn.events.size(),"event count");
                        for(int i=0;i<packets.size();i++){
                            var packet=packets.get(i);var e=turn.events.get(i);var p=e.p;
                            check(Arrays.equals(packet.body(),wire(e))&&packet.except()==-1&&packet.radius()==64&&
                                    packet.effect().equals(new calcite.game.Vec3(p.x(),p.y(),p.z())),"native event body/order");
                        }
                        check(disk.atomic.get()==3&&edits.equals(done<2?List.of(MOVE,EXPIRE,REMOVE):List.of(MOVE,EXPIRE,REMOVE,A))&&
                                editFlags.stream().allMatch(i->i==3),"one combined edit per discharge and bloom release");
                    }
                }
                var doc=disk.read(CENTER).orElseThrow();
                check(doc.tag().children().get("block_entities").equals(rows(row(A,list(fixture.turns.get(done-1).rows)))),"all physical cursor rows");
                check(disk.vein(doc,MOVE)==MOVED&&disk.vein(doc,EXPIRE)==EXPIRED&&disk.vein(doc,REMOVE)==0,"physical discharge");
                var queues=TICKS.read(CENTER,doc.tag());
                check(queues.blocks().equals(pass==0?List.of(new Saved(KIND,A,1,0)):List.of())&&queues.fluids().isEmpty(),"physical bloom queue");
            }
        }finally{try(var files=Files.walk(root)){for(var file:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(file);}}
        System.out.println("dry full-vein discharge: 63 native mask state IDs, three atomic terrain+cursor saves, "+nDraws.get()+" exact draw bounds, four exact wire events, cold reopen and bounded exposed turn refusal");
    }
    private static final class Columns implements TicketedStockChunks.Storage {
        private final Path dir;
        final AtomicInteger atomic=new AtomicInteger();
        Columns(Path dir){this.dir=dir;}
        Optional<ChunkNbtDocument> read(ChunkPos p)throws IOException{
            try(var f=AnvilRegionFile.openReadOnly(dir,p.regionX(),p.regionZ())){return ChunkNbtDocument.readFrom(f,p);}
            catch(NoSuchFileException missing){return Optional.empty();}
        }
        void write(ChunkNbtDocument doc)throws IOException{
            var p=doc.position();try(var f=AnvilRegionFile.open(dir,p.regionX(),p.regionZ(),true)){doc.writeTo(f,AnvilCompression.DEFLATE,1);}
        }
        public Optional<FreshStockLighting.Full> load(ChunkPos p)throws IOException{
            var doc=read(p).orElse(null);
            if(doc==null){
                doc=ChunkNbtDocument.createFull(p,0);
                for(int y=0;y<2;y++){
                    var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
                    if(y==0)INITIAL.forEach((at,s)->{if((at.x()>>4)==p.x()&&(at.z()>>4)==p.z())palette.set(at.x()&15,at.y(),at.z()&15,s);});
                    doc=doc.withSection(ChunkSectionNbt.create(y).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette));
                }
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
                if(p.equals(CENTER)){f.put("block_entities",START);f.putAll(TICKS.pack(0,new SavedChunkTicks.Queues(List.of(new Saved(KIND,A,2,0)),List.of())).children());}
                doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            var decoded=SavedChunkFeed.decodeStock(doc,BOUNDS);
            return Optional.of(new FreshStockLighting.Full(decoded.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean ok)throws IOException{
            check(ok.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"physical owner compare and save");
            if(p.equals(CENTER)){
                var rows=(ListTag)after.tag().children().get("block_entities");
                var targets=List.of(MOVE,EXPIRE,REMOVE);var initial=List.of(START_A,START_B,START_C);var updated=List.of(AFTER_A,AFTER_B,AFTER_C);
                int[] states={MOVED,EXPIRED,0};
                for(int i=0;i<targets.size();i++){
                    int old=vein(before,targets.get(i)),next=vein(after,targets.get(i));
                    if(old==FULL&&next==states[i]){
                        check(rows.elements().get(i).equals(updated.get(i)),"same physical discharge and cursor receipt "+i);
                        atomic.incrementAndGet();
                    }else if(next==FULL)check(rows.elements().get(i).equals(initial.get(i)),"no partial cursor save "+i);
                }
            }
            write(after);
        }
        int vein(ChunkNbtDocument doc,BlockPos pos){
            return doc.section(0).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow()
                    .get(pos.x()&15,pos.y(),pos.z()&15);
        }
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated g,AtomicBoolean ok){throw new AssertionError("unexpected generation");}
    }
    private static final class Immediate extends AbstractExecutorService{
        public void execute(Runnable job){job.run();}
        public void shutdown(){}
        public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}
        public boolean isTerminated(){return false;}
        public boolean awaitTermination(long t,TimeUnit u){return true;}
    }
}
