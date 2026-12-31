package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.FlowingFluid.Direction;
import calcite.game.MovementShapeCatalog;
import calcite.game.ScheduledBlockTicks.Saved;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.random.RandomGenerator;

public final class StockLecternCatalystTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final BlockPos P=new BlockPos(7,6,7),C=new BlockPos(6,6,7),LAMP=new BlockPos(8,5,7),K=new BlockPos(11,6,11);
    private static final String WRITTEN="minecraft:written_book_content",WRITABLE="minecraft:writable_book_content";
    private static int state(String id,String... kv){
        var props=new HashMap<String,Tag>();for(int i=0;i<kv.length;i+=2)props.put(kv[i],new StringTag(kv[i+1]));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+id),"properties",new CompoundTag(props))));
    }
    private static int lectern(String facing,boolean book,boolean powered){
        return state("lectern","facing",facing,"has_book",""+book,"powered",""+powered);
    }
    private static int comparator(boolean powered){return state("comparator","facing","east","mode","compare","powered",""+powered);}
    private static int lamp(boolean on){return state("redstone_lamp","lit",""+on);}
    private static int catalyst(boolean bloom){return state("sculk_catalyst","bloom",""+bloom);}
    private static final int LECTERN=state("lectern"),COMP=state("comparator"),CATALYST=state("sculk_catalyst"),LAMP_KIND=state("redstone_lamp");
    private static final Map<BlockPos,Integer> INITIAL=Map.of(P,lectern("east",true,true),C,comparator(false),
            P.offset(0,-1,0),state("stone"),C.offset(0,-1,0),state("stone"),LAMP,lamp(true),K,catalyst(true));
    private record Edit(BlockPos pos,int state){}
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static CompoundTag book(String id,Map<String,Tag> patch){
        return new CompoundTag(Map.of("id",new StringTag("minecraft:"+id),"count",new IntTag(1),"components",new CompoundTag(patch)));
    }
    private static CompoundTag pages(int n){
        var rows=new ArrayList<Tag>();for(int i=0;i<n;i++)rows.add(new StringTag("page "+i));
        return new CompoundTag(Map.of("pages",new ListTag(n==0?0:8,rows)));
    }
    private static Map<String,Tag> lecternTags(Tag book,Tag page){
        var fields=new HashMap<String,Tag>();if(book!=null)fields.put("Book",book);if(page!=null)fields.put("Page",page);
        return fields;
    }
    private static CompoundTag positioned(BlockPos pos,String type,Map<String,Tag> content){
        var f=new LinkedHashMap<>(content);f.put("id",new StringTag("minecraft:"+type));
        f.put("x",new IntTag(pos.x()));f.put("y",new IntTag(pos.y()));f.put("z",new IntTag(pos.z()));return new CompoundTag(f);
    }
    private static final CompoundTag LECTERN_ROW=positioned(P,"lectern",lecternTags(book("writable_book",Map.of(WRITABLE,pages(5))),new IntTag(1)));
    private static final CompoundTag CATALYST_ROW=positioned(K,"sculk_catalyst",Map.of("cursors",new ListTag(10,List.of(new CompoundTag(Map.of(
            "pos",new IntArrayTag(new int[]{K.x(),K.y(),K.z()}),"charge",new IntTag(31),"update_delay",new IntTag(2)))))));
    private static final CompoundTag COMP_ROW=positioned(C,"comparator",Map.of("OutputSignal",new IntTag(0)));
    private static void table(){
        int n=0;
        // Native f32 arithmetic, hashed independently by source operation/order.
        var out=new StringBuilder();
        for(String key:List.of(WRITTEN,WRITABLE))for(int pages=0;pages<=100;pages++){
            var b=book("writable_book",Map.of(key,pages(pages)));
            for(int page=-2;page<=pages+2;page++){
                var tags=lecternTags(b,new IntTag(page));
                int value=LiveAnalogOutputs.lecternSignal(true,tags);
                out.append(value).append('\n');n++;
                check(LiveAnalogOutputs.lecternSignal(false,tags)==0,"has_book gate");
            }
        }
        try{String hash=HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(out.toString().getBytes(java.nio.charset.StandardCharsets.US_ASCII)));
            check(hash.equals("7aafdff70ca64847cbf12889d39e533b489edae36ede6bbfaea10f908cb44034"),"source float table "+hash);}
        catch(java.security.NoSuchAlgorithmException impossible){throw new AssertionError(impossible);}
        check(n==11110,"page rows");
        check(LiveAnalogOutputs.lecternSignal(true,Map.of())==14,"missing book gives no content");
        check(LiveAnalogOutputs.lecternSignal(true,lecternTags(book("writable_book",Map.of()),null))==15,"writable default");
        check(LiveAnalogOutputs.lecternSignal(true,lecternTags(book("writable_book",Map.of("!"+WRITABLE,new CompoundTag(Map.of()))),null))==14,"removed default");
        check(LiveAnalogOutputs.lecternSignal(true,lecternTags(book("written_book",Map.of()),null))==14,"written default absent");
        check(LiveAnalogOutputs.lecternSignal(true,lecternTags(book("writable_book",Map.of(WRITTEN,new IntTag(1),WRITABLE,pages(9))),new IntTag(0)))==15,"malformed written component precedes writable");
        check(LiveAnalogOutputs.lecternSignal(true,lecternTags(book("writable_book",Map.of(WRITTEN,pages(3),WRITABLE,pages(9))),new ShortTag((short)2)))==1,"Page must be int");
        check(LiveAnalogOutputs.lecternSignal(true,lecternTags(book("writable_book",Map.of(WRITTEN,pages(3),WRITABLE,pages(9))),new IntTag(1)))==8,"written first");
    }
    private static void directions(LiveBlockUpdates blocks){
        int n=0;for(String f:List.of("north","south","east","west"))for(boolean book:List.of(true,false))for(boolean pow:List.of(true,false)){
            int state=lectern(f,book,pow);check(blocks.source(state),"lectern source");
            for(var d:Direction.values()){
                check(blocks.weak(state,P,d,true)==(pow?15:0),"weak");
                check(blocks.strong(state,P,d,true)==(pow&&d==Direction.UP?15:0),"strong");n+=2;
            }
        }check(n==192,"direction values");
    }
    private static int output(LivePlayWorld world){
        return ((IntTag)world.blockEntity(C).orElseThrow().children().get("OutputSignal")).value();
    }
    private record NativeComparator(int initialOutput,int finalOutput,long due,int priority){}
    private static NativeComparator nativeComparator()throws IOException{
        List<String> rows;
        try(var in=Objects.requireNonNull(StockLecternCatalystTest.class.getResourceAsStream("stock-lectern-recheck-native.tsv"));
            var reader=new java.io.BufferedReader(new java.io.InputStreamReader(in,java.nio.charset.StandardCharsets.US_ASCII))){rows=reader.lines().toList();}
        check(rows.equals(List.of(
                "support|"+state("stone")+"|true|"+R.blockType(COMP),
                "refresh|1|4|true|-1|0|O:4,W:"+comparator(true)+":2,F:5:6:7,A:5",
                "recheck|3|4|true|5|0|N:6:6:7,Q:2:0:5,N:6:6:7,Q:2:0:5",
                "refresh|5|15|true|-1|0|O:15,F:5:6:7,A:5",
                "collected|6|15|true|-1|0|N:6:6:7",
                "invalid|false")),"exact native ordinary support/notification/comparator source rows "+rows);
        var first=rows.get(1).split("[|]");var queued=rows.get(2).split("[|]");var last=rows.get(3).split("[|]");
        return new NativeComparator(Integer.parseInt(first[2]),Integer.parseInt(last[2]),Long.parseLong(queued[4]),Integer.parseInt(queued[5]));
    }
    public static void main(String[] args)throws Exception{
        table();var nativeComparator=nativeComparator();
        String asset=System.getenv("CALCITE_TEST_FEATURE_FACTS");
        if(asset==null||asset.isBlank())asset=Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_PLAY_ASSETS"),"pinned stock feature facts")).resolve("features.gz").toString();
        var facts=StockFluidFacts.open(Path.of(asset));
        check(facts.rigidSupport(state("stone"),Direction.UP.ordinal())&&!facts.rigidSupport(0,Direction.UP.ordinal()),"native ordinary stone/air rigid support");
        var dir=Files.createTempDirectory("lectern-catalyst-owner");var disk=new Columns(dir);
        var age=new AtomicLong();var edits=new ArrayList<Edit>();var effects=new AtomicInteger();
        try{
            for(int pass=0;pass<2;pass++){
                var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                            new TicketedStockSimulation.Hooks(){
                                public void block(calcite.game.ScheduledBlockTicks.Owned t){bref[0].tick(t.tick().kind(),t.tick().position());}
                                public void fluid(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError("fluid tick");}
                                public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                            },age::get)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var world=new LivePlayWorld(level,false,e->{
                        if(e.block()==null)return;
                        var p=calcite.world.BlockPos.unpack(e.block().packedPosition());
                        var at=new BlockPos(p.x(),p.y(),p.z());
                        edits.add(new Edit(at,e.block().stateId()));
                        if(at.equals(C))check(wref[0].updateFlags()==2,"native comparator powered-state publication flags");
                        bref[0].changed(e,wref[0].updateFlags());
                    });wref[0]=world;world.bind(sim);
                    var localEffects=new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){effects.incrementAndGet();}
                        public void event(BlockPos p,int id,int data){effects.incrementAndGet();}
                        public void sound(BlockPos p,String id){effects.incrementAndGet();}
                        public void blockChanged(BlockPos p){effects.incrementAndGet();}
                    };
                    var noDraw=new RandomGenerator(){public long nextLong(){throw new AssertionError("no source draws");}};
                    var unknown=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),localEffects,noDraw,1,2,false,false,false);
                    var unknownBlocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),unknown,512);
                    check(unknown.rigidSupport(C.offset(0,-1,0),world.state(C.offset(0,-1,0)).orElseThrow())==-1,"unproved support stays UNKNOWN");
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),facts,localEffects,noDraw,1,2,false,false,false);
                    check(fluids.rigidSupport(C.offset(0,-1,0),world.state(C.offset(0,-1,0)).orElseThrow())==1,"physical native rigid support");
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);
                    bref[0]=blocks;sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    check(level.blocksTicking(CENTER),"held ticking column");directions(blocks);
                    if(pass==0){
                        age.set(1);sim.tickAt(true,age.get(),0);
                        check(output(world)==4&&world.state(C).orElseThrow()==comparator(true),"real comparator from page 1 of 5");
                        check(output(world)==nativeComparator.initialOutput(),"actual first native comparator output");
                        check(world.state(P).orElseThrow()==lectern("east",true,true)&&world.state(K).orElseThrow()==catalyst(true),"later scheduled blocks not due");
                        check(world.blockEntity(P).orElseThrow().equals(LECTERN_ROW),"lectern content unchanged");
                        check(edits.equals(List.of(new Edit(C,comparator(true)))),"first actual comparator publication");
                    }else{
                        age.set(2);sim.tickAt(true,age.get(),0);
                        check(world.state(P).orElseThrow()==lectern("east",true,false)&&output(world)==4,"lectern releases weak/directed strong power but keeps analog");
                        check(world.state(LAMP).orElseThrow()==lamp(true)&&world.hasBlockTick(LAMP_KIND,LAMP),"block below's neighbor lamp release queued");
                        age.set(3);sim.tickAt(true,age.get(),0);
                        check(world.state(K).orElseThrow()==catalyst(false)&&world.blockEntity(K).orElseThrow().equals(CATALYST_ROW),"catalyst cursors intact");
                        // The existing local block-entity owner can update a held saved page;
                        // no menu or player ingress is introduced by this test.
                        check(world.blockEntityField(P,"Page",new IntTag(4)),"real saved page edit");
                        check(!world.willBlockTickThisTick(COMP,C),"ordinary comparator not in collected batch");
                        // The exact former incomplete fixture must still refuse
                        // the receiver; never turn UNKNOWN support into a guess.
                        unknownBlocks.analogChanged(P);
                        check(!world.hasBlockTick(COMP,C)&&output(world)==4,"UNKNOWN support cannot schedule the comparator");
                        blocks.analogChanged(P);
                        check(world.hasBlockTick(COMP,C),"ordinary comparator recheck");
                        blocks.analogChanged(P); // same pending key must not create a second tick or change delay
                        sim.checkpoint(3);
                        var intermediate=disk.read(CENTER).orElseThrow();var pending=TICKS.read(CENTER,intermediate.tag());
                        check(pending.blocks().contains(new Saved(COMP,C,(int)(nativeComparator.due()-age.get()),nativeComparator.priority())),"native physical comparator delay/priority");
                        check(pending.blocks().size()==2&&pending.blocks().contains(new Saved(COMP,C,2,0))&&
                                pending.blocks().contains(new Saved(LAMP_KIND,LAMP,3,0))&&pending.fluids().isEmpty(),"physical page recheck and existing lamp queue");
                        var intermediateRows=(ListTag)intermediate.tag().children().get("block_entities");
                        check(((CompoundTag)intermediateRows.elements().get(0)).children().get("Page").equals(new IntTag(4))&&
                                ((CompoundTag)intermediateRows.elements().get(2)).children().get("OutputSignal").equals(new IntTag(4)),"physical page saved before comparator due");
                        age.set(5);sim.tickAt(true,age.get(),0);
                        check(output(world)==15&&world.state(C).orElseThrow()==comparator(true)&&world.state(LAMP).orElseThrow()==lamp(true),"last page output, lamp still pending");
                        check(output(world)==nativeComparator.finalOutput(),"actual final native comparator output");
                        age.set(6);sim.tickAt(true,age.get(),0);
                        check(world.state(LAMP).orElseThrow()==lamp(false),"real below-neighbor lamp release");
                        check(edits.equals(List.of(new Edit(C,comparator(true)),new Edit(P,lectern("east",true,false)),new Edit(K,catalyst(false)),new Edit(LAMP,lamp(false)))),"ordered real publications "+edits);
                    }
                    check(effects.get()==0,"no invented effects");
                }
                var doc=disk.read(CENTER).orElseThrow();var saved=TICKS.read(CENTER,doc.tag());
                var queued=pass==0?List.of(new Saved(LECTERN,P,1,0),new Saved(CATALYST,K,2,0)):List.of();
                check(saved.blocks().equals(queued)&&saved.fluids().isEmpty(),"physical queue receipt "+saved);
                var rows=(ListTag)doc.tag().children().get("block_entities");
                var finalLectern=pass==0?LECTERN_ROW:positioned(P,"lectern",lecternTags(book("writable_book",Map.of(WRITABLE,pages(5))),new IntTag(4)));
                var finalComp=positioned(C,"comparator",Map.of("OutputSignal",new IntTag(pass==0?4:15)));
                check(rows.elements().equals(List.of(finalLectern,CATALYST_ROW,finalComp)),"physical saved book, catalyst and comparator rows");
            }
        }finally{try(var files=Files.walk(dir)){for(var file:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(file);}}
        System.out.println("stock lectern/catalyst: 11110 source float page outputs, 192 directional strengths, actual comparator 4→15, lectern below-neighbor lamp and bloom release, physical Anvil queues/rows, native actual comparator notification and UNKNOWN support refusal");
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
                if(p.equals(CENTER)){f.put("block_entities",new ListTag(10,List.of(LECTERN_ROW,CATALYST_ROW,COMP_ROW)));f.putAll(TICKS.pack(0,
                        new SavedChunkTicks.Queues(List.of(new Saved(COMP,C,1,0),new Saved(LECTERN,P,2,0),new Saved(CATALYST,K,3,0)),List.of())).children());}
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
