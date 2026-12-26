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

public final class StockRegrowCatalystTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final BlockPos A=new BlockPos(5,6,5),B=new BlockPos(1,6,1),C=new BlockPos(1,6,12),D=new BlockPos(1,6,7);
    private static final BlockPos REGROW=new BlockPos(8,6,8),EXISTING=new BlockPos(12,6,8),
            ONE=new BlockPos(3,6,3),TWO=new BlockPos(3,6,11),CROSS=new BlockPos(17,6,5),PARTIAL=new BlockPos(6,6,12);
    private static final BlockPos EXPIRED=new BlockPos(2,6,8);
    private static final String DIM="minecraft:overworld";
    private static final String[] FACES={"down","up","north","south","west","east"};
    private static int state(String id,String... kv){
        var props=new HashMap<String,Tag>();for(int i=0;i<kv.length;i+=2)props.put(kv[i],new StringTag(kv[i+1]));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+id),"properties",new CompoundTag(props))));
    }
    private static int catalyst(boolean b){return state("sculk_catalyst","bloom",""+b);}
    private static final int KIND=state("sculk_catalyst");
    private static final int FULL=state("sculk_vein","down","true","up","true","north","true","south","true","west","true","east","true","waterlogged","false");
    private static final Map<BlockPos,Integer> INITIAL=geometry();
    private static Map<BlockPos,Integer> geometry(){
        var blocks=new HashMap<BlockPos,Integer>();int obsidian=state("obsidian");
        var cavities=List.of(REGROW,EXISTING,ONE,TWO,CROSS,PARTIAL);
        for(var p:cavities)for(int x=-1;x<=1;x++)for(int y=-1;y<=1;y++)for(int z=-1;z<=1;z++){
            int n=Math.abs(x)+Math.abs(y)+Math.abs(z);if(n==1||n==2)blocks.put(p.offset(x,y,z),obsidian);
        }
        for(var p:cavities)blocks.put(p,p.equals(EXISTING)?FULL:0);
        blocks.put(A,catalyst(true));blocks.put(B,catalyst(false));blocks.put(C,catalyst(false));blocks.put(D,catalyst(false));return blocks;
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
        var resource=StockRegrowCatalystTest.class.getResourceAsStream("stock-regrow-catalyst.tsv");
        try(var reader=new BufferedReader(new InputStreamReader(Objects.requireNonNull(resource),java.nio.charset.StandardCharsets.US_ASCII))){
            for(String line;(line=reader.readLine())!=null;){
                var p=line.split(" ");
                switch(p[0]){
                    case "solid" -> check(R.blockTypeId("minecraft:"+p[1])==Integer.parseInt(p[2])&&state(p[1])==Integer.parseInt(p[3]),"pinned native solid state");
                    case "tag" -> check(Integer.parseInt(p[1])==52,"pinned replaceable tag excludes obsidian");
                    case "vein" -> check(R.blockType(FULL)==Integer.parseInt(p[1])&&FULL==Integer.parseInt(p[2]),"pinned full dry vein");
                    case "sound_id" -> check(Integer.parseInt(p[1])==988,"pinned registered spread sound");
                    case "turn" -> {turn=new Turn(new ArrayList<>(),new ArrayList<>(),new ArrayList<>());turns.add(turn);}
                    case "row" -> turn.rows.add(cursor(p));
                    case "draw" -> turn.draws.add(new Draw(Integer.parseInt(p[1]),Integer.parseInt(p[2])));
                    case "event" -> turn.events.add(new Heard(new BlockPos(Integer.parseInt(p[1]),Integer.parseInt(p[2]),Integer.parseInt(p[3])),Integer.parseInt(p[4]),false));
                    case "sound" -> turn.events.add(new Heard(new BlockPos(Integer.parseInt(p[1]),Integer.parseInt(p[2]),Integer.parseInt(p[3])),0,true));
                    default -> throw new AssertionError(line);
                }
            }
        }
        check(turns.size()==7,"source fixture");
        return new Fixture(turns);
    }
    private static final CompoundTag START_A=row(A,list(List.of(
            new Cursor(EXPIRED,0,0,1,1),new Cursor(REGROW,9,0,1,63),
            new Cursor(EXISTING,1,0,1,63),new Cursor(REGROW,3,2,0,17))));
    private static final CompoundTag AFTER_A=row(A,list(List.of(new Cursor(REGROW,7,1,1,63))));
    private static final CompoundTag MULTIPLE=row(B,list(List.of(new Cursor(ONE,7,0,1,63),new Cursor(TWO,7,0,1,63))));
    private static final CompoundTag FOREIGN=row(C,list(List.of(new Cursor(CROSS,8,0,1,63))));
    private static final CompoundTag OTHER=row(D,list(List.of(new Cursor(PARTIAL,8,0,1,3))));
    private static ListTag rows(CompoundTag first){return new ListTag(10,List.of(first,MULTIPLE,FOREIGN,OTHER));}
    // Independent native ClientboundLevelEvent field encoding (779 id 48).
    private static byte[] wire(Heard e)throws IOException{
        var bytes=new ByteArrayOutputStream();var out=new DataOutputStream(bytes);var p=e.p();
        if(e.sound()){
            out.writeByte(120);out.writeByte(0xdd);out.writeByte(7);out.writeByte(4);
            out.writeInt(p.x()*8+4);out.writeInt(p.y()*8+4);out.writeInt(p.z()*8+4);
            out.writeFloat(1f);out.writeFloat(1f);out.writeLong(0xe220a8397b1dcdafL);
            return bytes.toByteArray();
        }
        out.writeByte(48);out.writeInt(3006);
        out.writeLong(((p.x()&0x3ffffffL)<<38)|((p.z()&0x3ffffffL)<<12)|(p.y()&0xfffL));
        out.writeInt(e.data());out.writeBoolean(false);return bytes.toByteArray();
    }
    public static void main(String[] args)throws Exception{
        var fixture=fixture();var root=Files.createTempDirectory("stock-regrow-catalyst");var disk=new Columns(root);
        var age=new AtomicLong();var pubs=new LiveBlockPublications();var seeds=pubs.soundSeeds(DIM);
        var editFlags=new ArrayList<Integer>();var edits=new ArrayList<BlockPos>();var expected=new ArrayDeque<Draw>();var nDraws=new AtomicInteger();
        RandomGenerator random=new RandomGenerator(){
            public long nextLong(){throw new AssertionError("no long draw");}
            public int nextInt(int bound){
                var d=expected.poll();check(d!=null&&d.bound==bound,"exact source bound "+bound+" "+d);nDraws.incrementAndGet();return d.result;
            }
            public float nextFloat(){throw new AssertionError("fixed spread pitch");}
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
                        public void sound(BlockPos p,String id){throw new AssertionError("generic sound");}
                        public void stockSound(BlockPos p,String id,float volume,float pitch){
                            check(disk.atomic.get()==1&&world.blockEntity(A).orElseThrow().equals(AFTER_A),"atomic receipt before spread sound");
                            pubs.stockBlockSound(DIM,p,id,volume,pitch,seeds.getAsLong());
                        }
                        public void blockChanged(BlockPos p){throw new AssertionError("unexpected event");}
                    },random,1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                    cref[0]=new LiveCatalystCursors(level,world,blocks,fluids);sref[0]=new LiveStockStations(world,level,blocks,null);
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    check(level.blocksTicking(CENTER)&&world.state(CROSS).orElseThrow()==0,"held cross-column cavity");
                    check(world.state(REGROW).orElseThrow()==(done==0?0:FULL)&&world.blockEntity(A).orElseThrow().equals(done==0?START_A:AFTER_A),"physical before turn");
                    check(pubs.drain().isEmpty()&&expected.isEmpty(),"frozen unchanged");
                    while(done<(pass==0?1:7)){
                        var turn=fixture.turns.get(done);expected.addAll(turn.draws);int before=nDraws.get();
                        age.set(++done);sim.tickAt(true,age.get(),0);
                        check(expected.isEmpty()&&nDraws.get()-before==turn.draws.size(),"exact source draw count");
                        check(world.blockEntity(A).orElseThrow().equals(row(A,list(turn.rows))),"exact rows "+done);
                        check(world.blockEntity(B).orElseThrow().equals(MULTIPLE)&&world.blockEntity(C).orElseThrow().equals(FOREIGN)&&
                                world.blockEntity(D).orElseThrow().equals(OTHER),"multiple, foreign and partial regrow rows untouched");
                        check(world.state(REGROW).orElseThrow()==FULL&&world.state(EXISTING).orElseThrow()==FULL,"regrow remains after all charge use");
                        for(var p:List.of(ONE,TWO,CROSS,PARTIAL))check(world.state(p).orElseThrow()==0,"refused cavity intact");
                        var packets=pubs.drain();check(packets.size()==turn.events.size(),"event count");
                        for(int i=0;i<packets.size();i++){
                            var packet=packets.get(i);var e=turn.events.get(i);var p=e.p;
                            check(Arrays.equals(packet.body(),wire(e))&&packet.except()==-1&&packet.radius()==(e.sound?16:64)&&
                                    packet.effect().equals(new calcite.game.Vec3(p.x()+(e.sound?.5:0),p.y()+(e.sound?.5:0),p.z()+(e.sound?.5:0))),
                                    "native registered sound/event body and ordering "+done+"/"+i);
                        }
                        check(disk.atomic.get()==1&&edits.equals(done<2?List.of(REGROW):List.of(REGROW,A))&&
                                editFlags.equals(done<2?List.of(3):List.of(3,3)),"one regrow block write and bloom release");
                    }
                }
                var doc=disk.read(CENTER).orElseThrow();
                check(doc.tag().children().get("block_entities").equals(rows(row(A,list(fixture.turns.get(done-1).rows)))),"all physical rows");
                check(disk.vein(doc)==FULL,"physical regrow");
                var queues=TICKS.read(CENTER,doc.tag());
                check(queues.blocks().equals(pass==0?List.of(new Saved(KIND,A,1,0)):List.of())&&queues.fluids().isEmpty(),"physical bloom queue");
            }
        }finally{try(var files=Files.walk(root)){for(var file:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(file);}}
        System.out.println("isolated dry six-faced regrow: one atomic terrain+cursor save, seven turns "+nDraws.get()+" source bounds/draws, "+
                fixture.turns.stream().mapToInt(t->t.events.size()).sum()+" wire sound/events, charge exhausted, multiple/foreign/partial refusal, cold Anvil reopen");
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
                if(p.equals(CENTER)){f.put("block_entities",rows(START_A));f.putAll(TICKS.pack(0,new SavedChunkTicks.Queues(List.of(new Saved(KIND,A,2,0)),List.of())).children());}
                doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            var decoded=SavedChunkFeed.decodeStock(doc,BOUNDS);
            return Optional.of(new FreshStockLighting.Full(decoded.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean ok)throws IOException{
            check(ok.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"physical owner compare and save");
            if(p.equals(CENTER)){
                int old=vein(before),next=vein(after);
                var rows=(ListTag)after.tag().children().get("block_entities");
                if(old==0&&next==FULL){
                    check(rows.elements().getFirst().equals(AFTER_A),"same physical save contains new cursor");
                    atomic.incrementAndGet();
                }else if(next==0){
                    check(rows.elements().getFirst().equals(START_A),"no partial cursor save before vein");
                }
            }
            write(after);
        }
        int vein(ChunkNbtDocument doc){
            return doc.section(0).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow()
                    .get(REGROW.x()&15,REGROW.y(),REGROW.z()&15);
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
