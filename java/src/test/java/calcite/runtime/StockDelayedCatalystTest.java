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
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.random.RandomGenerator;

public final class StockDelayedCatalystTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final BlockPos A=new BlockPos(8,6,8),B=new BlockPos(12,6,3),C=new BlockPos(2,6,10),
            BAD=new BlockPos(3,6,3),STALE=new BlockPos(11,6,12);
    private static final String DIM="minecraft:overworld";
    private static final String[] FACES={"down","up","north","south","west","east"};
    private static int state(String id,String... kv){
        var props=new HashMap<String,Tag>();for(int i=0;i<kv.length;i+=2)props.put(kv[i],new StringTag(kv[i+1]));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+id),"properties",new CompoundTag(props))));
    }
    private static int catalyst(boolean b){return state("sculk_catalyst","bloom",""+b);}
    private static final int KIND=state("sculk_catalyst");
    private static final Map<BlockPos,Integer> INITIAL=Map.of(A,catalyst(true),B,catalyst(false),C,catalyst(false),BAD,catalyst(false),STALE,state("stone"));
    private record Cursor(BlockPos p,int charge,int delay,int decay,int faces){}
    private record Heard(BlockPos p,int data){}
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static Cursor item(int i){
        var p=new BlockPos(i%5-2,6+i%3,i/5-2);
        return switch(i){
            case 0 -> new Cursor(p,600,1,0,17);
            case 1 -> new Cursor(p,300,4,1,-1);
            case 2 -> new Cursor(p,250,5,1,0);
            default -> new Cursor(p,100+i*7,2+i%3,i%2,1<<(i%6));
        };
    }
    private static List<Cursor> inputA(){
        var list=new ArrayList<Cursor>();for(int i=0;i<25;i++)list.add(item(i));
        list.add(new Cursor(item(0).p,500,3,1,32));
        list.add(new Cursor(item(0).p,400,2,0,2));
        list.add(new Cursor(item(1).p,200,2,0,8));
        list.add(new Cursor(new BlockPos(-4,7,3),0,0,1,0));
        list.add(new Cursor(A.offset(1025,0,0),700,0,1,1));
        list.add(new Cursor(A.offset(1024,0,0),75,2,1,63));
        list.add(new Cursor(item(2).p,0,0,1,0));
        check(list.size()==32,"native cap");return List.copyOf(list);
    }
    private static List<Cursor> expectedA(){
        var list=new ArrayList<Cursor>();
        for(int i=0;i<25;i++){
            var c=item(i);
            if(i==1)list.add(new Cursor(c.p,500,1,c.decay,c.faces));
            else list.add(new Cursor(c.p,c.charge,c.delay-1,c.decay,c.faces));
        }
        // Overflow keeps the first 600 in place, the new smaller 500 is
        // selected as representative, then merges 400 retaining its east face.
        list.add(new Cursor(item(0).p,900,1,1,32));
        list.add(new Cursor(A.offset(1024,0,0),75,1,1,63));
        return List.copyOf(list);
    }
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
    private static final CompoundTag START_A=row(A,list(inputA())),AFTER_A=row(A,list(expectedA()));
    private static final CompoundTag MIXED=row(B,list(List.of(new Cursor(B,5,2,1,2),new Cursor(B.offset(1,0,0),20,0,1,1),
            new Cursor(B.offset(0,0,1),0,0,1,0),new Cursor(B.offset(1025,0,0),100,0,1,0))));
    private static final CompoundTag START_C=row(C,list(List.of(new Cursor(C.offset(1,0,0),0,0,1,0),
            new Cursor(C.offset(1025,0,0),100,0,1,1)))),AFTER_C=row(C,list(List.of()));
    private static final CompoundTag BAD_ROW=row(BAD,new ListTag(10,List.of(new CompoundTag(Map.of(
            "pos",new IntArrayTag(new int[]{0,7,0}),"charge",new IntTag(5),"update_delay",new IntTag(2),"custom",new IntTag(1))))));
    private static final CompoundTag STALE_ROW=row(STALE,list(List.of(new Cursor(STALE,50,2,1,1))));
    private static final ListTag START=new ListTag(10,List.of(START_A,MIXED,START_C,BAD_ROW,STALE_ROW));
    private static final ListTag AFTER=new ListTag(10,List.of(AFTER_A,MIXED,AFTER_C,BAD_ROW,STALE_ROW));
    private static final int EVENTS=28;
    private static final String EVENT_SHA="8ad01a21035648cc761724f4a6550cc87ac250a28f839bec04884bdc53c6879a";
    private static void eventWitness(List<Heard> rows)throws Exception{
        var bytes=new StringBuilder();for(var event:rows)bytes.append(event.p.x()).append(' ').append(event.p.y()).append(' ').append(event.p.z()).append(' ').append(event.data).append('\n');
        String sha=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes.toString().getBytes(java.nio.charset.StandardCharsets.US_ASCII)));
        check(rows.size()==EVENTS&&sha.equals(EVENT_SHA),"exact native map/discharge event order "+sha+" "+bytes);
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("stock-delayed-catalyst");var disk=new Columns(root);
        var age=new AtomicLong(0);var pubs=new LiveBlockPublications();var edits=new ArrayList<BlockPos>();
        try{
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
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("no spread");}
                        public void event(BlockPos p,int id,int data){pubs.levelEvent(DIM,p,id,data);}
                        public void sound(BlockPos p,String id){throw new AssertionError("no spread sound");}
                        public void blockChanged(BlockPos p){throw new AssertionError("no spread state");}
                    },new RandomGenerator(){public long nextLong(){throw new AssertionError("no charge use or RNG");}},1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                    cref[0]=new LiveCatalystCursors(level,world,blocks,fluids);sref[0]=new LiveStockStations(world,level,blocks,null);
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    check(level.blocksTicking(CENTER),"held ticking owner");
                    if(pass==0){
                        check(pubs.drain().isEmpty()&&world.blockEntity(A).orElseThrow().equals(START_A),"frozen tick unchanged");
                        age.set(1);sim.tickAt(true,age.get(),0);
                        check(world.blockEntity(A).orElseThrow().equals(AFTER_A),"merged exact canonical tuple list");
                        check(world.blockEntity(C).orElseThrow().equals(AFTER_C),"zero and far exhausted");
                        var heard=new ArrayList<Heard>();
                        for(var packet:pubs.drain()){
                            var event=(PlayBlockActionPackets.LevelEvent)PlayBlockActionPackets.readResponse(packet.body());
                            check(event.kind()==3006&&!event.global(),"real local sculk event");
                            heard.add(new Heard(BlockPos.unpack(event.packedPosition()),event.data()));
                        }
                        eventWitness(heard);check(edits.isEmpty(),"no block spread");
                    }else{
                        check(world.blockEntity(A).orElseThrow().equals(AFTER_A),"physical cold reopen");
                        age.set(2);sim.tickAt(true,age.get(),0);
                        check(pubs.drain().isEmpty()&&world.blockEntity(A).orElseThrow().equals(AFTER_A),"active row guarded, no partial delay update");
                        check(edits.equals(List.of(A))&&world.state(A).orElseThrow()==catalyst(false),"ordinary scheduled bloom release remains active");
                    }
                    check(world.blockEntity(B).orElseThrow().equals(MIXED)&&world.blockEntity(BAD).orElseThrow().equals(BAD_ROW)&&
                            world.blockEntity(STALE).orElseThrow().equals(STALE_ROW),"mixed/malformed/stale rows unchanged");
                }
                var doc=disk.read(CENTER).orElseThrow();
                check(doc.tag().children().get("block_entities").equals(AFTER),"all five actual Anvil rows");
                var queues=TICKS.read(CENTER,doc.tag());
                check(queues.blocks().equals(pass==0?List.of(new Saved(KIND,A,1,0)):List.of())&&queues.fluids().isEmpty(),"physical scheduled bloom delay");
            }
        }finally{try(var files=Files.walk(root)){for(var file:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(file);}}
        System.out.println("stock delayed catalyst: 32 cursor source rows, 27 persisted after merge/expiry, 26 distinct charge positions with rehash, "+EVENTS+" exact ordered level events, full active/malformed/stale refusal and Anvil reopen");
    }
    private static final class Columns implements TicketedStockChunks.Storage {
        private final Path dir;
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
                if(p.equals(CENTER)){f.put("block_entities",START);f.putAll(TICKS.pack(0,new SavedChunkTicks.Queues(List.of(new Saved(KIND,A,2,0)),List.of())).children());}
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
