package calcite.runtime;

import calcite.game.*;
import calcite.game.AuthoritativeMovement.Mode;
import calcite.game.PlayerBlockUse.Hand;
import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.random.RandomGenerator;

/** Actual selected player held sapling bone meal, native eligibility/particle use,
 * ordered feature or stage writes, protected target refusal and cold persistence. */
public final class StockLiveTreeMealTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final int ENTITY=619;
    private static final UUID PLAYER=new UUID(102,774);
    private static final int MEAL=StockItemData.id("minecraft:bone_meal");
    private static final int AIR=s("air"),DIRT=s("dirt"),GRASS=s("grass_block"),STONE=s("stone");
    private static final String[] NAMES={"oak_sapling","birch_sapling","spruce_sapling","jungle_sapling","acacia_sapling","cherry_sapling","dark_oak_sapling","pale_oak_sapling","poplar_sapling","azalea","flowering_azalea","spruce_sapling"};
    private static final int SHELF=R.blockTypeId("minecraft:shelf_mushroom"),ROOTED=s("rooted_dirt"),PODZOL=s("podzol[snowy=false]");
    private record Write(BlockPos pos,int state,int flags){}
    private record Row(int kind,int stage,int scene,int seed,boolean used,long random,List<Write> writes,List<String> ticks){}
    private static int s(String n){return BlockStateSyntax.parse(R,n,false).state();}
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static List<Row> rows(String fixture)throws Exception{
        var out=new ArrayList<Row>();Row row=null;
        try(var input=fixture!=null?Files.newBufferedReader(Path.of(fixture)):new BufferedReader(new InputStreamReader(new java.util.zip.GZIPInputStream(
                Objects.requireNonNull(StockLiveTreeMealTest.class.getResourceAsStream("/calcite/world/stock-live-tree-meal-native.tsv.gz"))),java.nio.charset.StandardCharsets.UTF_8))){
            for(String line;(line=input.readLine())!=null;){String[] f=line.split("\t");
                switch(f[0]){
                    case "S"->{row=new Row(Integer.parseInt(f[1]),Integer.parseInt(f[2]),Integer.parseInt(f[3]),Integer.parseInt(f[4]),f[5].equals("1"),Long.parseLong(f[6]),new ArrayList<>(),new ArrayList<>());out.add(row);}
                    case "W"->row.writes.add(new Write(new BlockPos(Integer.parseInt(f[1]),Integer.parseInt(f[2]),Integer.parseInt(f[3])),Integer.parseInt(f[4]),Integer.parseInt(f[5])));
                    case "T"->row.ticks.add(String.join("\t",Arrays.copyOfRange(f,1,f.length)));
                    default->throw new AssertionError(line);
                }
            }
        }return out;
    }
    private static boolean giant(Row r){return r.kind==11;}
    private static boolean azalea(Row r){return r.kind==9||r.kind==10;}
    private static boolean mega(Row r){return giant(r)||r.kind>=6&&r.kind<8&&r.scene!=2;}
    private static int depth(Row r){return giant(r)?64:32;}
    private static BlockPos selected(Row r){return new BlockPos(mega(r)?9:8,r.scene==3?(giant(r)?60:azalea(r)?26:28):(giant(r)?8:5),mega(r)?9:8);}
    private static List<BlockPos> sources(Row r){
        int width=mega(r)?2:1;var result=new ArrayList<BlockPos>();
        for(int z=0;z<width;z++)for(int x=0;x<width;x++)result.add(new BlockPos(8+x,selected(r).y(),8+z));return result;
    }
    private static int sapling(Row r,BlockPos p){return s(azalea(r)?NAMES[r.kind]:NAMES[r.kind]+"[stage="+(p.equals(selected(r))?r.stage:0)+"]");}
    private static int above(Row r){
        if(r.scene==1)return STONE;
        if(!azalea(r))return AIR;
        return switch(r.scene){case 2->s("water");case 4->s("oak_slab[waterlogged=true]");case 5->s("lava");default->AIR;};
    }
    private static int prior(Row r,BlockPos p){
        return sources(r).contains(p)?sapling(r,p):
                p.y()==StockLiveTreeTestTerrain.groundY(selected(r).y(),giant(r),r.scene,p.x(),p.z())?
                        StockLiveTreeTestTerrain.ground(giant(r),r.scene,p.x(),p.z()):
                p.equals(new BlockPos(8,selected(r).y()+1,8))?above(r):AIR;
    }
    private static AuthoritativeMovement.Snapshot motion(BlockPos p,Mode mode){
        var at=new Vec3(p.x()+.5,p.y(),p.z()-.5);var zero=new Vec3(0,0,0);
        var physics=new AuthoritativeMovement.Physics(at,zero,true,false,false,false,null,false);
        return new AuthoritativeMovement.Snapshot(physics,new AuthoritativeMovement.Angles(0,0),
                new AuthoritativeMovement.Profile(mode,AuthoritativeMovement.Abilities.SURVIVAL,AuthoritativeMovement.Posture.ON_FOOT,
                        AuthoritativeMovement.Body.PLAYER),at,at,zero,0,0,0,false,0,true,false);
    }


    private static void click(LiveBlockUseIngress input,BlockPos p,Hand hand,int seq,List<byte[]> self)throws Exception{
        input.receive(PlayBlockUsePackets.write(new PlayBlockUsePackets.UseItemOn(hand.ordinal(),p.pack(),1,.5f,.75f,.5f,false,false,seq)),self::add,c->true);
        var ack=new ArrayList<byte[]>();input.beginTick(ack::add);eq(1,ack.size());check(Arrays.equals(PlayDiggingBinding.ack(seq),ack.getFirst()),"ack");
    }
    private static String category(Row r){
        if(!r.used)return "refusal";
        if(r.writes.isEmpty())return "nochange";
        if(r.writes.stream().anyMatch(w->w.flags==19))return "tree";
        if(r.writes.stream().anyMatch(w->w.flags==818))return "rollback";
        return "advance";
    }
    private static String poplarVariant(Row row){
        if(row.kind!=8||!category(row).equals("tree"))return "";
        String color=row.writes.stream().map(w->R.blockName(R.blockType(w.state)))
                .filter(n->n.endsWith("_poplar_leaves")).findFirst().orElseThrow();
        return color+":"+row.writes.stream().anyMatch(w->R.blockType(w.state)==SHELF);
    }
    private static String giantVariant(Row r){
        if(!giant(r)||!Set.of("tree","rollback").contains(category(r)))return "";
        var cursor=new WorldgenRandom.Legacy(r.seed);
        cursor.nextInt(1);cursor.nextInt(2);cursor.nextFloat();
        return cursor.nextInt(2)==0?"mega_spruce":"mega_pine";
    }
    private static List<WorldChunk> fixtureHeld(Row r){
        var held=new ArrayList<WorldChunk>();var at=selected(r);
        for(int i=0;i<9;i++){
            var c=new WorldChunk(0,depth(r)/16,ChunkProperties.vanilla26_4_1());
            int ox=(i%3-1)*16,oz=(i/3-1)*16;
            for(int x=0;x<16;x++)for(int z=0;z<16;z++)c.setBlock(x,
                    StockLiveTreeTestTerrain.groundY(at.y(),giant(r),r.scene,x+ox,z+oz),z,
                    StockLiveTreeTestTerrain.ground(giant(r),r.scene,x+ox,z+oz));
            if(i==4){
                for(var p:sources(r))c.setBlock(p.x(),p.y(),p.z(),sapling(r,p));
                if(above(r)!=AIR)c.setBlock(8,at.y()+1,8,above(r));
            }
            held.add(c);
        }
        return held;
    }
    // Full native source corpus, independently of the representative
    // physical packet/saved-world cases below. For an actual growth draw
    // compare the entire detached plan including temporary source removal
    // and restoration, not just its terminal palette.
    private static void azaleaCorpus(Path facts,List<Row> rows)throws Exception{
        if(rows.stream().noneMatch(StockLiveTreeMealTest::azalea))return;
        var planner=StockLiveTreePlan.open(facts);int checked=0,writes=0,trees=0;
        for(var r:rows)if(azalea(r)){
            var at=selected(r);var cursor=new WorldgenRandom.Legacy(r.seed);
            int top=at.y()+planner.shortestHeight(NAMES[r.kind])+2;
            boolean valid=top>=0&&top<32&&planner.dry(above(r));
            eq(r.used,valid);
            List<Write> actual=List.of();long after;
            if(valid&&(double)cursor.nextFloat()<0.45){
                cursor.nextInt(1); // actual single-entry grower list
                var pos=new calcite.world.BlockPos(at.x(),at.y(),at.z());
                var plan=planner.prepare("azalea_tree",pos,List.of(pos),fixtureHeld(r),cursor.snapshot()).orElseThrow();
                actual=plan.edits().stream().map(w->new Write(new BlockPos(w.pos().x(),w.pos().y(),w.pos().z()),w.after(),w.flags())).toList();
                after=plan.random().seed();if(plan.success())trees++;
            }else after=cursor.snapshot().seed();
            eq(r.random,after);eq(r.writes,actual);writes+=actual.size();checked++;
        }
        System.out.println(checked+" exact azalea native decisions/plans, "+trees+" trees, "+writes+" ordered writes");
    }
    private static void giantCorpus(Path facts,List<Row> rows)throws Exception{
        if(rows.stream().noneMatch(StockLiveTreeMealTest::giant))return;
        var planner=StockLiveTreePlan.open(facts);int checked=0,writes=0,trees=0;
        for(var r:rows)if(giant(r)){
            var at=selected(r);var cursor=new WorldgenRandom.Legacy(r.seed);
            cursor.nextInt(1);cursor.nextInt(2); // native target validity normal then mega
            int top=at.y()+planner.shortestHeight("spruce_sapling");
            boolean valid=top>=0&&top<depth(r);eq(r.used,valid);
            List<Write> actual=List.of();long after;
            if(valid&&(double)cursor.nextFloat()<0.45){
                if(r.stage==0){
                    actual=List.of(new Write(at,s("spruce_sapling[stage=1]"),260));after=cursor.snapshot().seed();
                }else{
                    String feature=cursor.nextInt(2)==0?"mega_spruce":"mega_pine";
                    var points=sources(r).stream().map(p->new calcite.world.BlockPos(p.x(),p.y(),p.z())).toList();
                    var plan=planner.prepare(feature,points.getFirst(),points,fixtureHeld(r),cursor.snapshot()).orElseThrow();
                    actual=plan.edits().stream().map(w->new Write(new BlockPos(w.pos().x(),w.pos().y(),w.pos().z()),w.after(),w.flags())).toList();
                    after=plan.random().seed();if(plan.success())trees++;
                }
            }else after=cursor.snapshot().seed();
            eq(r.random,after);eq(r.writes,actual);writes+=actual.size();checked++;
        }
        System.out.println(checked+" exact giant spruce native decisions/plans, "+trees+" trees, "+writes+" ordered writes");
    }
    public static void main(String[] args)throws Exception{
        Path facts=Path.of(args[0]);var nativeRows=rows(args.length>1?args[1]:null);
        azaleaCorpus(facts,nativeRows);giantCorpus(facts,nativeRows);
        var root=Files.createTempDirectory("stock-tree-meal");var unique=new LinkedHashMap<String,Row>();
        // One representative of each independent source outcome per
        // species/initial stage/scene. All the native rows remain sealed.
        for(var r:nativeRows)unique.putIfAbsent(r.kind+":"+r.stage+":"+r.scene+":"+category(r)+":"+poplarVariant(r)+":"+giantVariant(r),r);
        int changes=0,ticks=0,trees=0,noChange=0,advance=0,rollback=0,refused=0,used=0,controls=0,shelves=0,rooted=0,podzols=0;
        var shelfTrees=new HashSet<String>();var azaleaTrees=new HashSet<String>();var giantTrees=new HashSet<String>();
        try{
            int run=0;
            for(var r:unique.values()){
                var dir=Files.createDirectory(root.resolve(""+run++));var disk=new Columns(dir,r);
                var trace=new ArrayList<Write>();var ref=new LivePlayWorld[1];var blockRef=new LiveBlockUpdates[1];
                var finalStates=new LinkedHashMap<BlockPos,Integer>();var expected=new ArrayList<Write>();
                for(var w:r.writes){int old=finalStates.getOrDefault(w.pos,prior(r,w.pos));if(old!=w.state){expected.add(w);finalStates.put(w.pos,w.state);}}
                var point=selected(r);
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),true,TICKS,()->0L,disk.bounds);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),new TicketedStockSimulation.Hooks(){
                        public void block(ScheduledBlockTicks.Owned t){}public void fluid(ScheduledBlockTicks.Owned t){}
                        public void save(BlockPos.ChunkPos at,SavedChunkTicks.Queues q,long time)throws IOException{ref[0].saveTicks(at,q,time,TICKS);}
                    })){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,31))));
                    for(var p:level.fullDemand()){level.startWork(p,true);level.startWork(p,false);}
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var world=new LivePlayWorld(level,true,e->{
                        var p=calcite.world.BlockPos.unpack(e.block().packedPosition());
                        trace.add(new Write(new BlockPos(p.x(),p.y(),p.z()),e.block().stateId(),ref[0].updateFlags()));
                        blockRef[0].changed(e,ref[0].updateFlags());
                    });ref[0]=world;world.bind(sim);
                    var random=new StockLevelRandom(r.seed);var peers=new ArrayList<byte[]>();var self=new ArrayList<byte[]>();
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),StockFluidFacts.open(facts),new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("drop");}
                        public void event(BlockPos p,int id,int data){throw new AssertionError("event");}
                        public void eventFrom(BlockPos p,int id,int data,int except){eq(point,p);eq(1505,id);eq(15,data);eq(ENTITY,except);peers.add(PlayDiggingBinding.levelEvent(id,p,data,false));}
                        public void sound(BlockPos p,String id){throw new AssertionError("unexpected sound");}
                        public void blockChanged(BlockPos p){}
                    },random,1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);blockRef[0]=blocks;
                    blocks.bindStockTreeMeal(new LiveMatureSapling(world,blocks,StockLiveTreePlan.open(facts)));
                    var current=new AtomicReference<>(motion(point,run%2==0?Mode.CREATIVE:Mode.SURVIVAL));
                    boolean creative=current.get().profile().mode()==Mode.CREATIVE;var hand=run%3==0?Hand.OFF:Hand.MAIN;
                    int slot=hand==Hand.MAIN?36:45,count=run%4==0?1:3;
                    var stack=new Stack(MEAL,count,List.of());var stats=new PlayerStatistics(false);
                    var stock=new StockPlayInventoryOwner(null,0,()->true);stock.ingress().attach();stock.bindStatistics(stats);stock.withMode(()->current.get().profile().mode());
                    stock.inventory().setMenuSlot(slot,stack);var finishes=new AtomicInteger();var swings=new ArrayList<Hand>();var protectedAt=new AtomicReference<BlockPos>();
                    var input=new LiveBlockUseIngress(world,blocks,stock,current::get,()->false,0,depth(r),p->true,p->p.equals(protectedAt.get()),box->true,h->{},null,false,MovementShapeCatalog.builtin(),PLAYER);
                    input.withPlayerEntity(ENTITY);input.withStockBoneMeal(origin->{eq(current.get().position(),origin);finishes.incrementAndGet();},
                        (h,send)->{swings.add(h);send.accept(PlayHeldInputBinding.swing(ENTITY,h,PlayerHeldInput.Animation.DEFAULT));});
                    sim.bindRandomTicks(()->0,random);sim.tickAt(false,0,0);trace.clear();
                    boolean guardedShelf=r.kind==8&&r.writes.stream().anyMatch(w->R.blockType(w.state)==SHELF);
                    boolean guardedRoot=azalea(r)&&r.writes.stream().anyMatch(w->w.state==ROOTED);
                    boolean guardedGround=giant(r)&&r.writes.stream().anyMatch(w->w.state==PODZOL);
                    if(category(r).equals("tree")&&(r.kind<8&&controls<4||guardedShelf||guardedRoot||guardedGround)){
                        // A chosen edit outside the user's allowed target
                        // set must reject before the actual stream or hand.
                        var leaf=r.writes.stream().filter(w->guardedShelf?R.blockType(w.state)==SHELF:guardedRoot?w.state==ROOTED:guardedGround?w.state==PODZOL:w.flags==19&&!w.pos.equals(point)).findFirst().orElseThrow();
                        protectedAt.set(leaf.pos);var cut=random.snapshot();
                        click(input,point,hand,1,self);
                        eq(cut,random.snapshot());eq(stack,stock.inventory().menuSlot(slot));eq(List.of(),trace);eq(List.of(),peers);eq(List.of(),swings);eq(0,finishes.get());eq(0,stats.value("minecraft:used","minecraft:bone_meal"));
                        protectedAt.set(null);self.clear();controls++;
                    }
                    click(input,point,hand,2,self);eq(r.random,random.snapshot().seed());
                    if(!expected.equals(trace)){int i=0;while(i<expected.size()&&i<trace.size()&&expected.get(i).equals(trace.get(i)))i++;
                        throw new AssertionError(r+" @"+i+" expected "+(i<expected.size()?expected.get(i):"END")+" got "+(i<trace.size()?trace.get(i):"END"));}
                    int left=count-(!creative&&r.used?1:0);eq(left==0?null:new Stack(MEAL,left,List.of()),stock.inventory().menuSlot(slot));
                    eq(r.used?1:0,stats.value("minecraft:used","minecraft:bone_meal"));eq(r.used&&count>1?1:0,finishes.get());
                    eq(r.used?List.of(hand):List.of(),swings);eq(r.used?1:0,peers.size());
                    if(r.used){check(Arrays.equals(self.getFirst(),peers.getFirst()),"same requester/peer particle");check(Arrays.equals(self.get(1),PlayHeldInputBinding.swing(ENTITY,hand,PlayerHeldInput.Animation.DEFAULT)),"server swing after particle");}
                    for(var state:finalStates.entrySet())eq(state.getValue(),world.state(state.getKey()).orElseThrow());
                    sim.checkpoint(0);
                    var fs=new PlayerSaveFiles(dir.resolve("playerdata"),Clock.systemUTC());var sf=new PlayerStatisticsFiles(dir);
                    fs.save(PLAYER,StockPlayerSlots.write(new CompoundTag(Map.of("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION))),stock.inventory(),stock.selected()));sf.save(PLAYER,stats);
                    var restored=new StockPlayInventoryOwner(fs.load(PLAYER).orElseThrow().data(),0,()->true);
                    eq(stock.inventory().menuSlot(slot),restored.inventory().menuSlot(slot));eq(r.used?1:0,sf.load(PLAYER,false).orElseThrow().value("minecraft:used","minecraft:bone_meal"));
                }
                for(var state:finalStates.entrySet()){
                    var p=state.getKey();var c=new ChunkPos(p.x()>>4,p.z()>>4);var doc=disk.read(c).orElseThrow();
                    var palette=doc.section(p.y()>>4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow();
                    eq(state.getValue(),palette.get(p.x()&15,p.y()&15,p.z()&15));
                }
                var expectedTicks=new HashMap<ChunkPos,List<String>>();
                for(String tick:r.ticks){String[] f=tick.split("\t");var c=new ChunkPos(Integer.parseInt(f[1])>>4,Integer.parseInt(f[3])>>4);expectedTicks.computeIfAbsent(c,ignored->new ArrayList<>()).add(tick);}
                for(int dz=-1;dz<=1;dz++)for(int dx=-1;dx<=1;dx++){
                    var c=new ChunkPos(dx,dz);var doc=disk.read(c).orElseThrow();var actual=new ArrayList<String>();
                    for(var t:TICKS.read(c,doc.tag()).blocks()){var p=t.position();actual.add(R.blockType(t.kind())+"\t"+p.x()+"\t"+p.y()+"\t"+p.z()+"\t"+t.delay()+"\t"+t.priority());}
                    eq(expectedTicks.getOrDefault(c,List.of()),actual);ticks+=actual.size();
                }
                changes+=expected.size();if(r.used)used++;
                for(var w:expected){
                    if(R.blockType(w.state)==SHELF){shelves++;shelfTrees.add(poplarVariant(r));}
                    if(w.state==ROOTED){rooted++;azaleaTrees.add(NAMES[r.kind]);eq(point.offset(0,-1,0),w.pos);}
                    if(w.state==PODZOL){podzols++;giantTrees.add(giantVariant(r));}
                }
                switch(category(r)){case "tree"->trees++;case "advance"->advance++;case "nochange"->noChange++;case "rollback"->rollback++;default->refused++;}
            }
            if(nativeRows.stream().anyMatch(r->r.kind==8))eq(Set.of("minecraft:red_poplar_leaves:true","minecraft:orange_poplar_leaves:true","minecraft:yellow_poplar_leaves:true"),shelfTrees);
            if(nativeRows.stream().anyMatch(StockLiveTreeMealTest::azalea))eq(Set.of("azalea","flowering_azalea"),azaleaTrees);
            if(nativeRows.stream().anyMatch(StockLiveTreeMealTest::giant))eq(Set.of("mega_spruce","mega_pine"),giantTrees);
            System.out.println(nativeRows.size()+" native source rows; "+unique.size()+" actual UseItemOn: "+used+" used ("+trees+" trees, "+advance+" stage, "+noChange+" no-change, "+rollback+" rollback), "+refused+" invalid, "+changes+" physical changed writes, "+ticks+" native cold leaf schedules, "+controls+" protected feature refusals, "+shelves+" cold attached shelves, "+rooted+" cold rooted soils, "+podzols+" cold podzol changes; both hands and creative");
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    private static final class Columns implements TicketedStockChunks.Storage{
        final Path dir;final boolean sky;final SavedChunkFeed.Dimension bounds;final Row row;
        Columns(Path dir,Row row){this.dir=dir;this.sky=true;this.row=row;bounds=new SavedChunkFeed.Dimension(0,depth(row)/16,true);}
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
                for(int section=0;section<depth(row)/16;section++){
                    var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),AIR);
                    int py=selected(row).y();
                    for(int x=0;x<16;x++)for(int z=0;z<16;z++){
                        int wx=(p.x()<<4)+x,wz=(p.z()<<4)+z,gy=StockLiveTreeTestTerrain.groundY(py,giant(row),row.scene,wx,wz);
                        if(gy>>4==section)palette.set(x,gy&15,z,StockLiveTreeTestTerrain.ground(giant(row),row.scene,wx,wz));
                    }
                    if(p.equals(CENTER)){
                        for(var source:sources(row))if(source.y()>>4==section)palette.set(source.x(),source.y()&15,source.z(),sapling(row,source));
                        if(above(row)!=AIR&&(py+1)>>4==section)palette.set(8,(py+1)&15,8,above(row));
                    }
                    doc=doc.withSection(ChunkSectionNbt.create(section).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette).withLight(true,new NibbleLayer(15)));
                }
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
                doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            var decoded=SavedChunkFeed.decodeStock(doc,bounds);
            return Optional.of(new FreshStockLighting.Full(decoded.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean ok)throws IOException{
            check(ok.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"physical compare and save");
            write(after);
        }
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated g,AtomicBoolean ok){throw new AssertionError("generation");}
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
