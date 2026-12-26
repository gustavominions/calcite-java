package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.MovementShapeCatalog;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.random.RandomGenerator;

/** Actual isolated native full-collision substrate conversions, both palettes and cursor one physical receipt. */
public final class StockSubstrateCatalystTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final String DIM="minecraft:overworld";
    private static final String[] FACES={"down","up","north","south","west","east"};
    private static final int STONE=state("stone"),OBSIDIAN=state("obsidian"),SCULK=state("sculk"),FULL=vein(63),CAT=state("sculk_catalyst","bloom","false");
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static int state(String id,String... kv){
        var props=new HashMap<String,Tag>();for(int i=0;i<kv.length;i+=2)props.put(kv[i],new StringTag(kv[i+1]));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+id),"properties",new CompoundTag(props))));
    }
    private static int vein(int mask){
        if(mask==0)return 0;var props=new LinkedHashMap<String,Tag>();
        for(int i=0;i<6;i++)props.put(FACES[i],new StringTag(Boolean.toString((mask&(1<<i))!=0)));
        props.put("waterlogged",new StringTag("false"));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:sculk_vein"),"properties",new CompoundTag(props))));
    }
    private static BlockPos pos(String[] p,int i){return new BlockPos(Integer.parseInt(p[i]),Integer.parseInt(p[i+1]),Integer.parseInt(p[i+2]));}
    private record Case(int slot,BlockPos origin,BlockPos center,BlockPos target,int charge,int mask,int choices){
        Case(int slot,BlockPos origin,BlockPos center,BlockPos target,int charge,int mask){
            this(slot,origin,center,target,charge,mask,63&~mask);
        }
        List<BlockPos> supports(){
            var steps=new int[][]{{0,-1,0},{0,1,0},{0,0,-1},{0,0,1},{-1,0,0},{1,0,0}};
            var out=new ArrayList<BlockPos>();
            for(int d=0;d<6;d++)if((choices&(1<<d))!=0)out.add(center.offset(steps[d][0],steps[d][1],steps[d][2]));
            return out;
        }
    }
    private record Cursor(BlockPos pos,int charge,int delay,int decay,int faces){}
    private record Draw(int bound,int result){}
    private record Heard(BlockPos pos,boolean sound,byte[] bytes){}
    private record Turn(Map<Integer,Cursor> rows,List<Draw> draws,List<Heard> effects){}
    private record Fixture(List<Case> cases,List<Turn> turns){}
    private static Fixture fixture(String resource)throws IOException{
        var cases=new ArrayList<Case>();var turns=new ArrayList<Turn>();Turn turn=null;
        try(var r=new BufferedReader(new InputStreamReader(Objects.requireNonNull(StockSubstrateCatalystTest.class.getResourceAsStream(resource)),java.nio.charset.StandardCharsets.US_ASCII))){
            for(String line;(line=r.readLine())!=null;){
                var p=line.split(" ");switch(p[0]){
                    case "solid" -> check(R.blockTypeId("minecraft:"+p[1])==Integer.parseInt(p[2])&&state(p[1])==Integer.parseInt(p[3]),"pinned native solids");
                    case "tag","substrate" -> check(Integer.parseInt(p[1])==52,"native replaceable tag");
                    case "state" -> check(vein(Integer.parseInt(p[1]))==Integer.parseInt(p[2]),"native vein state");
                    case "turn" -> {turn=new Turn(new HashMap<>(),new ArrayList<>(),new ArrayList<>());turns.add(turn);}
                    case "case" -> {
                        int mask=Integer.parseInt(p[12]);
                        cases.add(new Case(Integer.parseInt(p[1]),pos(p,2),pos(p,5),pos(p,8),Integer.parseInt(p[11]),mask,
                                p.length==14?Integer.parseInt(p[13]):63&~mask));
                    }
                    case "draw" -> turn.draws().add(new Draw(Integer.parseInt(p[1]),Integer.parseInt(p[2])));
                    case "row" -> turn.rows().put(Integer.parseInt(p[1]),new Cursor(pos(p,2),Integer.parseInt(p[5]),Integer.parseInt(p[6]),Integer.parseInt(p[7]),Integer.parseInt(p[8])));
                    case "event","sound" -> turn.effects().add(new Heard(pos(p,1),p[0].equals("sound"),HexFormat.of().parseHex(p[p.length-1])));
                    default -> throw new AssertionError(line);
                }
            }
        }
        check(cases.size()==6&&turns.size()==2&&turns.getFirst().draws().size()==81,"native fixture sizes");return new Fixture(cases,turns);
    }
    private static CompoundTag save(Cursor c){
        var f=new LinkedHashMap<String,Tag>();
        f.put("pos",new IntArrayTag(new int[]{c.pos.x(),c.pos.y(),c.pos.z()}));if(c.charge!=0)f.put("charge",new IntTag(c.charge));
        if(c.delay!=0)f.put("update_delay",new IntTag(c.delay));if(c.decay!=1)f.put("decay_delay",new IntTag(c.decay));
        if(c.faces>=0){var faces=new ArrayList<Tag>();for(int i=0;i<6;i++)if((c.faces&(1<<i))!=0)faces.add(new StringTag(FACES[i]));
            f.put("facings",new ListTag(faces.isEmpty()?0:8,faces));}
        return new CompoundTag(f);
    }
    private static CompoundTag row(BlockPos origin,List<Cursor> cursors){
        return new CompoundTag(Map.of("id",new StringTag("minecraft:sculk_catalyst"),"x",new IntTag(origin.x()),"y",new IntTag(origin.y()),
                "z",new IntTag(origin.z()),"cursors",new ListTag(cursors.isEmpty()?0:10,cursors.stream().map(c->(Tag)save(c)).toList())));
    }
    private static CompoundTag initial(Case c){return row(c.origin,List.of(new Cursor(c.center,c.charge,0,1,63)));}
    private static CompoundTag result(Case c,Turn t){
        var cursor=t.rows.get(c.slot);return row(c.origin,cursor==null?List.of():List.of(cursor));
    }
    private static final List<Case> GUARDS=List.of(
            new Case(6,new BlockPos(3,24,3),new BlockPos(3,18,3),new BlockPos(4,18,3),7,31),
            new Case(7,new BlockPos(8,24,3),new BlockPos(8,18,3),new BlockPos(9,18,3),7,31),
            new Case(8,new BlockPos(13,24,3),new BlockPos(13,18,3),new BlockPos(14,18,3),7,31),
            new Case(9,new BlockPos(15,24,10),new BlockPos(15,18,10),new BlockPos(16,18,10),7,31));
    private static CompoundTag guard(Case c){
        if(c.slot==8)return row(c.origin,List.of(new Cursor(c.center,c.charge,0,1,63),new Cursor(c.center,2,1,1,63)));
        return initial(c);
    }
    private static void envelope(Map<BlockPos,Integer> geometry,BlockPos center){
        for(int z=-1;z<=1;z++)for(int y=-1;y<=1;y++)for(int x=-1;x<=1;x++){
            int n=Math.abs(x)+Math.abs(y)+Math.abs(z);if(n==1||n==2)geometry.put(center.offset(x,y,z),OBSIDIAN);
        }
    }
    private static Map<BlockPos,Integer> geometry(Fixture fixture){
        var out=new HashMap<BlockPos,Integer>();var all=new ArrayList<>(fixture.cases);all.addAll(GUARDS);
        for(var c:all){envelope(out,c.center);for(var support:c.supports())envelope(out,support);}
        for(var c:all){out.put(c.center,FULL);for(var support:c.supports())out.put(support,STONE);out.put(c.origin,CAT);}
        out.put(GUARDS.get(0).center.offset(-1,0,0),STONE); // multiple substrates
        out.put(GUARDS.get(1).target.offset(1,0,0),0); // exposed from converted substrate only
        return out;
    }
    private record Edit(BlockPos pos,int before,int after){}
    public static void main(String[] args)throws Exception{run("stock-substrate-catalyst.tsv",false);}
    static void run(String resource,boolean multiple)throws Exception{
        var fixture=fixture(resource);var root=Files.createTempDirectory("stock-substrate-catalyst");
        if(multiple){
            check(fixture.cases.stream().allMatch(c->Integer.bitCount(c.choices)>1),"multiple candidates");
            check(fixture.cases.stream().map(c->c.mask).distinct().count()==6,"six distinct native shuffle winners");
            check(fixture.cases.stream().mapToInt(c->Integer.bitCount(c.choices)-1).sum()==15,"fifteen unchosen native supports");
            check(fixture.cases.stream().filter(c->Integer.numberOfTrailingZeros(c.choices)!=Integer.numberOfTrailingZeros(63&~c.mask)).count()==4,
                    "native shuffle, not lowest directional ordinal");
        }
        var columns=new Columns(root,fixture);var age=new AtomicLong();var pubs=new LiveBlockPublications();var seeds=pubs.soundSeeds(DIM);
        var expected=new ArrayDeque<Draw>();var draws=new AtomicInteger();var edits=new ArrayList<Edit>();
        RandomGenerator random=new RandomGenerator(){
            public long nextLong(){throw new AssertionError("unexpected long draw");}
            public float nextFloat(){throw new AssertionError("unexpected pitch draw");}
            public int nextInt(int bound){var d=expected.pollFirst();check(d!=null&&d.bound==bound,"exact source RNG bound "+bound+" "+d);draws.incrementAndGet();return d.result;}
        };
        try{
            for(int pass=0;pass<2;pass++){
                var wref=new LivePlayWorld[1];var bref=new LiveBlockUpdates[1];var cref=new LiveCatalystCursors[1];var sref=new LiveStockStations[1];
                try(var level=new TicketedStockLevel(2,1,columns,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                            new TicketedStockSimulation.Hooks(){
                                public void block(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError("no scheduled block actions");}
                                public void fluid(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError("dry fixture");}
                                public void blockEntities(Set<BlockPos.ChunkPos> cols)throws IOException{sref[0].tick(cols,null,cref[0]);}
                                public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                            },age::get)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var world=new LivePlayWorld(level,false,e->{
                        var p=BlockPos.unpack(e.block().packedPosition());check(wref[0].updateFlags()==3,"native ordinary flags");
                        edits.add(new Edit(p,wref[0].previousState(),e.block().stateId()));
                        bref[0].changed(e,wref[0].updateFlags());
                    });wref[0]=world;world.bind(sim);
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("no drops");}
                        public void event(BlockPos p,int id,int data){throw new AssertionError("generic event");}
                        public void eventFrom(BlockPos p,int id,int data,int except){pubs.levelEventFrom(DIM,p,id,data,except);}
                        public void stockSound(BlockPos p,String id,float volume,float pitch){
                            check(id.equals("minecraft:block.sculk.spread")&&volume==1&&pitch==1,"native registered spread sound");
                            pubs.stockBlockSound(DIM,p,id,volume,pitch,seeds.getAsLong());
                        }
                        public void sound(BlockPos p,String id){throw new AssertionError("direct sound");}
                        public void blockChanged(BlockPos p){throw new AssertionError("unexpected block effect");}
                    },random,1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                    cref[0]=new LiveCatalystCursors(level,world,blocks,fluids);sref[0]=new LiveStockStations(world,level,blocks,null);
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    check(level.blocksTicking(CENTER)&&pubs.drain().isEmpty()&&expected.isEmpty(),"frozen actual FULL owner");
                    for(var c:fixture.cases)check(world.state(c.target).orElseThrow()==(pass==0?STONE:SCULK)&&world.state(c.center).orElseThrow()==(pass==0?FULL:vein(c.mask))
                            &&world.blockEntity(c.origin).orElseThrow().equals(pass==0?initial(c):result(c,fixture.turns.getFirst())),"physical before pass");
                    var turn=fixture.turns.get(pass);expected.addAll(turn.draws);int before=draws.get();age.incrementAndGet();sim.tickAt(true,age.get(),0);
                    check(expected.isEmpty()&&draws.get()-before==turn.draws.size(),"native source draw count, refused rows silent");
                    var expectedEdits=new ArrayList<Edit>();
                    for(var c:fixture.cases){
                        expectedEdits.add(new Edit(c.target,STONE,SCULK));expectedEdits.add(new Edit(c.center,FULL,vein(c.mask)));
                        check(world.state(c.target).orElseThrow()==SCULK&&world.state(c.center).orElseThrow()==vein(c.mask)
                                &&world.blockEntity(c.origin).orElseThrow().equals(result(c,turn)),"native substrate and discharge "+c.slot);
                        for(var support:c.supports())if(!support.equals(c.target))
                            check(world.state(support).orElseThrow()==STONE,"unchosen native substrate retained "+c.slot);
                    }
                    check(edits.equals(expectedEdits)&&columns.atomic.get()==6,"two ordinary edits in native order, one physical save each");
                    for(var c:GUARDS)check(world.state(c.center).orElseThrow()==FULL&&world.state(c.target).orElseThrow()==STONE
                            &&world.blockEntity(c.origin).orElseThrow().equals(guard(c)),"unadmitted geometry untouched "+c.slot);
                    check(world.state(GUARDS.getFirst().center.offset(-1,0,0)).orElseThrow()==STONE,
                            "exposed alternate substrate refused before choosing any winner");
                    var packets=pubs.drain();check(packets.size()==turn.effects.size(),"effect count");
                    for(int i=0;i<packets.size();i++){
                        var packet=packets.get(i);var e=turn.effects.get(i);var p=e.pos;
                        Vec3 effect=e.sound?new Vec3(p.x()+.5,p.y()+.5,p.z()+.5):new Vec3(p.x(),p.y(),p.z());
                        check(Arrays.equals(packet.body(),e.bytes)&&packet.except()==-1&&packet.radius()==(e.sound?16:64)
                                &&packet.effect().equals(effect),"exact ordered source-format effect "+i);
                    }
                    if(pass==1){
                        // Subsequent active sculk is next to a partial vein: this
                        // is outside the admitted geometry, not a native claim.
                        int drawsBefore=draws.get();age.incrementAndGet();sim.tickAt(true,age.get(),0);
                        check(draws.get()==drawsBefore&&pubs.drain().isEmpty()&&edits.equals(expectedEdits)&&columns.atomic.get()==6,
                                "unsupported later active geometry draws or edits");
                        for(var c:fixture.cases)check(world.blockEntity(c.origin).orElseThrow().equals(result(c,turn)),"unsupported later cursor unchanged");
                    }
                }
                var doc=columns.read(CENTER).orElseThrow();var rows=(ListTag)doc.tag().children().get("block_entities");
                for(var c:fixture.cases){
                    check(columns.block(doc,c.target)==SCULK&&columns.block(doc,c.center)==vein(c.mask)
                            &&rows.elements().get(c.slot).equals(result(c,fixture.turns.get(pass))),"cold physical exact receipt");
                    for(var support:c.supports())if(!support.equals(c.target))
                        check(columns.block(doc,support)==STONE,"cold unchosen native substrate retained");
                }
                for(var c:GUARDS)check(rows.elements().get(c.slot).equals(guard(c)),"physical refused cursor unchanged");
                var queue=TICKS.read(CENTER,doc.tag());check(queue.blocks().isEmpty()&&queue.fluids().isEmpty(),"no delayed side effects");
            }
        }finally{try(var files=Files.walk(root)){for(var file:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(file);}}
        System.out.println((multiple?"multi-candidate shuffled":"isolated")+" dry substrate conversion: 6 directions, 12 native edit publications in 6 atomic palette+cursor saves, "+draws.get()+" exact draws, 15 exact wire effects, cold reopen, four guards unchanged");
    }
    private static final class Columns implements TicketedStockChunks.Storage{
        private final Path dir;private final Fixture fixture;private final Map<BlockPos,Integer> initial;
        final AtomicInteger atomic=new AtomicInteger();
        Columns(Path dir,Fixture fixture){this.dir=dir;this.fixture=fixture;initial=geometry(fixture);}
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
                    final int section=y;var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
                    initial.forEach((at,s)->{if((at.x()>>4)==p.x()&&(at.y()>>4)==section&&(at.z()>>4)==p.z())palette.set(at.x()&15,at.y()&15,at.z()&15,s);});
                    doc=doc.withSection(ChunkSectionNbt.create(y).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette));
                }
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
                if(p.equals(CENTER)){var rows=new ArrayList<Tag>();fixture.cases.forEach(c->rows.add(initial(c)));GUARDS.forEach(c->rows.add(guard(c)));
                    f.put("block_entities",new ListTag(10,rows));}
                doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            var decoded=SavedChunkFeed.decodeStock(doc,BOUNDS);
            return Optional.of(new FreshStockLighting.Full(decoded.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean ok)throws IOException{
            check(ok.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"physical owner compare and save");
            if(p.equals(CENTER)){
                var rows=(ListTag)after.tag().children().get("block_entities");
                for(var c:fixture.cases){
                    int old=block(before,c.target),next=block(after,c.target);
                    if(old==STONE&&next==SCULK){
                        check(block(before,c.center)==FULL&&block(after,c.center)==vein(c.mask)
                                &&rows.elements().get(c.slot).equals(result(c,fixture.turns.getFirst())),"both palette edits and cursor inseparable "+c.slot);
                        atomic.incrementAndGet();
                    }else if(next==STONE)check(block(after,c.center)==FULL&&rows.elements().get(c.slot).equals(initial(c)),"no pre-commit discharge/cursor save "+c.slot);
                }
            }
            write(after);
        }
        int block(ChunkNbtDocument doc,BlockPos p){
            return doc.section(p.y()>>4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow().get(p.x()&15,p.y()&15,p.z()&15);
        }
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated g,AtomicBoolean ok){throw new AssertionError("unexpected generation");}
    }
    private static final class Immediate extends AbstractExecutorService{
        public void execute(Runnable job){job.run();}
        public void shutdown(){}public List<Runnable> shutdownNow(){return List.of();}public boolean isShutdown(){return false;}
        public boolean isTerminated(){return false;}public boolean awaitTermination(long t,TimeUnit u){return true;}
    }
}
