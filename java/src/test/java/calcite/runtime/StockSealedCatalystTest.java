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

public final class StockSealedCatalystTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final BlockPos A=new BlockPos(1,6,1), B=new BlockPos(1,6,13), EXPOSED=new BlockPos(15,12,15);
    private static final List<BlockPos> SCULK=List.of(new BlockPos(3,6,2),new BlockPos(4,6,2),new BlockPos(3,6,3),
            new BlockPos(12,6,11),new BlockPos(13,6,11),new BlockPos(12,6,12),new BlockPos(8,6,6));
    private static final String DIM="minecraft:overworld";
    private static final String[] FACES={"down","up","north","south","west","east"};
    private static int state(String id,String... kv){
        var props=new HashMap<String,Tag>();for(int i=0;i<kv.length;i+=2)props.put(kv[i],new StringTag(kv[i+1]));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+id),"properties",new CompoundTag(props))));
    }
    private static int catalyst(boolean b){return state("sculk_catalyst","bloom",""+b);}
    private static final int KIND=state("sculk_catalyst");
    private static final Map<BlockPos,Integer> INITIAL=geometry();
    private static Map<BlockPos,Integer> geometry(){
        var blocks=new HashMap<BlockPos,Integer>();
        int[] solid={state("stone"),state("deepslate"),state("obsidian")};
        for(int x=2;x<=14;x++)for(int z=1;z<=14;z++)for(int y=5;y<=7;y++)
            blocks.put(new BlockPos(x,y,z),solid[(x+y+z)%3]);
        for(var p:SCULK)blocks.put(p,state("sculk"));
        blocks.put(EXPOSED,state("sculk"));blocks.put(A,catalyst(true));blocks.put(B,catalyst(false));return blocks;
    }
    private record Cursor(BlockPos p,int charge,int delay,int decay,int faces){}
    private record Heard(BlockPos p,int data){}
    private record Draw(int bound,int result){}
    private record Turn(List<Cursor> rows,List<Draw> draws,List<Heard> events){}
    private record Fixture(List<Cursor> input,List<Turn> turns){}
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
        var cursors=new ArrayList<Cursor>();var turns=new ArrayList<Turn>();Turn turn=null;
        var resource=StockSealedCatalystTest.class.getResourceAsStream("stock-sealed-catalyst.tsv");
        try(var reader=new BufferedReader(new InputStreamReader(Objects.requireNonNull(resource),java.nio.charset.StandardCharsets.US_ASCII))){
            for(String line;(line=reader.readLine())!=null;){
                var p=line.split(" ");
                switch(p[0]){
                    case "solid" -> check(R.blockTypeId("minecraft:"+p[1])==Integer.parseInt(p[2])&&state(p[1])==Integer.parseInt(p[3]),"pinned native solid state");
                    case "input" -> cursors.add(cursor(p));
                    case "turn" -> {turn=new Turn(new ArrayList<>(),new ArrayList<>(),new ArrayList<>());turns.add(turn);}
                    case "row" -> turn.rows.add(cursor(p));
                    case "draw" -> turn.draws.add(new Draw(Integer.parseInt(p[1]),Integer.parseInt(p[2])));
                    case "event" -> turn.events.add(new Heard(new BlockPos(Integer.parseInt(p[1]),Integer.parseInt(p[2]),Integer.parseInt(p[3])),Integer.parseInt(p[4])));
                    default -> throw new AssertionError(line);
                }
            }
        }
        check(turns.size()==3&&cursors.size()==10,"source fixture");
        return new Fixture(cursors,turns);
    }
    private static final CompoundTag MIXED=row(B,list(List.of(
            new Cursor(new BlockPos(7,6,6),5,0,1,0),new Cursor(EXPOSED,32,0,1,0),
            new Cursor(new BlockPos(8,6,6),5,8,1,4))));
    // Independent native ClientboundLevelEvent field encoding (779 id 48).
    private static byte[] wire(Heard e)throws IOException{
        var bytes=new ByteArrayOutputStream();var out=new DataOutputStream(bytes);var p=e.p();
        out.writeByte(48);out.writeInt(3006);
        out.writeLong(((p.x()&0x3ffffffL)<<38)|((p.z()&0x3ffffffL)<<12)|(p.y()&0xfffL));
        out.writeInt(e.data());out.writeBoolean(false);return bytes.toByteArray();
    }
    public static void main(String[] args)throws Exception{
        var fixture=fixture();var root=Files.createTempDirectory("stock-sealed-catalyst");
        var disk=new Columns(root);disk.start=new ListTag(10,List.of(row(A,list(fixture.input)),MIXED));
        var age=new AtomicLong(0);var pubs=new LiveBlockPublications();var edits=new ArrayList<BlockPos>();var expected=new ArrayDeque<Draw>();
        var nDraws=new AtomicInteger();
        RandomGenerator random=new RandomGenerator(){
            public long nextLong(){throw new AssertionError("unexpected long draw");}
            public int nextInt(int bound){
                var draw=expected.poll();check(draw!=null&&draw.bound==bound,"source exact nextInt bound "+bound+" vs "+draw);
                nDraws.incrementAndGet();return draw.result;
            }
            public float nextFloat(){throw new AssertionError("no spread/growth pitch");}
        };
        try{
            int done=0;
            for(int pass=0;pass<2;pass++){
                var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];var sref=new LiveStockStations[1];var cref=new LiveCatalystCursors[1];
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                            new TicketedStockSimulation.Hooks(){
                                public void block(calcite.game.ScheduledBlockTicks.Owned t){bref[0].tick(t.tick().kind(),t.tick().position());}
                                public void fluid(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError("fluid");}
                                public void blockEntities(Set<BlockPos.ChunkPos> cols)throws IOException{sref[0].tick(cols,null,cref[0]);}
                                public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                            },age::get)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var world=new LivePlayWorld(level,false,e->{
                        if(e.block()==null)return;
                        var p=calcite.world.BlockPos.unpack(e.block().packedPosition());
                        edits.add(new BlockPos(p.x(),p.y(),p.z()));
                        bref[0].changed(e,wref[0].updateFlags());
                    });wref[0]=world;world.bind(sim);
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("no terrain spread");}
                        public void event(BlockPos p,int id,int data){throw new AssertionError("generic event");}
                        public void eventFrom(BlockPos p,int id,int data,int except){pubs.levelEventFrom(DIM,p,id,data,except);}
                        public void sound(BlockPos p,String id){throw new AssertionError("no spread sound");}
                        public void blockChanged(BlockPos p){throw new AssertionError("no terrain state");}
                    },random,1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                    cref[0]=new LiveCatalystCursors(level,world,blocks,fluids);sref[0]=new LiveStockStations(world,level,blocks,null);
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    check(level.blocksTicking(CENTER),"held ticking owner");
                    check(world.blockEntity(A).orElseThrow().equals(row(A,list(done==0?fixture.input:fixture.turns.get(done-1).rows))),"initial/physical reopen");
                    check(pubs.drain().isEmpty()&&expected.isEmpty()&&world.blockEntity(B).orElseThrow().equals(MIXED),"frozen state exact");
                    int until=pass==0?1:3;
                    while(done<until){
                        var turn=fixture.turns.get(done);expected.addAll(turn.draws);int before=nDraws.get();
                        age.set(++done);sim.tickAt(true,age.get(),0);
                        check(expected.isEmpty()&&nDraws.get()-before==turn.draws.size(),"all source draws in order");
                        check(world.blockEntity(A).orElseThrow().equals(row(A,list(turn.rows))),"exact updated rows "+done);
                        check(world.blockEntity(B).orElseThrow().equals(MIXED),"whole exposed mixed row refused, no RNG");
                        var heard=new ArrayList<Heard>();var rows=pubs.drain();
                        check(rows.size()==turn.events.size(),"event count");
                        for(int i=0;i<rows.size();i++){
                            var packet=rows.get(i);
                            check(Arrays.equals(packet.body(),wire(turn.events.get(i))),"native raw event body "+done+"/"+i);
                            var e=(PlayBlockActionPackets.LevelEvent)PlayBlockActionPackets.readResponse(packet.body());
                            var p=BlockPos.unpack(e.packedPosition());heard.add(new Heard(p,e.data()));
                            check(e.kind()==3006&&!e.global()&&packet.except()==-1&&packet.radius()==64&&
                                    packet.effect().equals(new calcite.game.Vec3(p.x(),p.y(),p.z())),"native level-event envelope");
                        }
                        check(heard.equals(turn.events),"native event order "+done+" "+heard);
                        check(edits.equals(done<2?List.of():List.of(A)),"only scheduled bloom release edits terrain");
                    }
                }
                var doc=disk.read(CENTER).orElseThrow();var rows=fixture.turns.get(done-1).rows;
                check(doc.tag().children().get("block_entities").equals(new ListTag(10,List.of(row(A,list(rows)),MIXED))),"exact physical catalyst rows");
                var queues=TICKS.read(CENTER,doc.tag());
                check(queues.blocks().equals(pass==0?List.of(new Saved(KIND,A,1,0)):List.of())&&queues.fluids().isEmpty(),"real bloom queue");
            }
        }finally{try(var files=Files.walk(root)){for(var file:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(file);}}
        System.out.println("active sealed catalyst: 3 turns, "+nDraws.get()+" exact bounds/draws, "+fixture.turns.stream().mapToInt(t->t.events.size()).sum()+" ordered level events; physical cursor rows/cold reopen, mixed active refusal");
    }
    private static final class Columns implements TicketedStockChunks.Storage {
        private final Path dir;
        ListTag start;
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
                    if(p.equals(CENTER)&&y==0)INITIAL.forEach((at,s)->palette.set(at.x(),at.y(),at.z(),s));
                    doc=doc.withSection(ChunkSectionNbt.create(y).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette));
                }
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
                if(p.equals(CENTER)){f.put("block_entities",start);f.putAll(TICKS.pack(0,new SavedChunkTicks.Queues(List.of(new Saved(KIND,A,2,0)),List.of())).children());}
                doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            var decoded=SavedChunkFeed.decodeStock(doc,BOUNDS);
            return Optional.of(new FreshStockLighting.Full(decoded.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean ok)throws IOException{
            check(ok.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"physical owner compare and save");
            write(after);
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
