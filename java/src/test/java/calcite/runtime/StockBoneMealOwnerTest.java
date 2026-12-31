package calcite.runtime;

import calcite.game.*;
import calcite.game.AuthoritativeMovement.Mode;
import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.PlayerBlockUse.Hand;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.*;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Held UseItemOn packets, authoritative RNG, physical MCA and cold inventory/stat reopening. */
public final class StockBoneMealOwnerTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final SavedChunkTicks.Queues EMPTY=new SavedChunkTicks.Queues(List.of(),List.of());
    private static final UUID PLAYER=new UUID(123,789);
    private static final int ENTITY=918;
    private static final BlockPos P=new BlockPos(7,5,7);
    private static final int MEAL=StockItemData.id("minecraft:bone_meal");
    private static int s(String n){return StockBoneMeal.state(n);}
    private static void require(boolean ok,String what){if(!ok)throw new AssertionError(what);}
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static void put(LivePlayWorld w,BlockPos p,int id)throws Exception{if(w.state(p).orElseThrow()!=id)require(w.replace(p,id,2).isPresent(),"set "+p);}
    private static void cold(Columns disk,BlockPos p,int id)throws Exception{
        var d=disk.read(new ChunkPos(p.x()>>4,p.z()>>4)).orElseThrow();
        var cells=d.section(p.y()>>4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow();
        eq(id,cells.get(p.x()&15,p.y()&15,p.z()&15));
    }
    private static AuthoritativeMovement.Snapshot motion(BlockPos p,Mode mode){
        var at=new Vec3(p.x()+.5,p.y(),p.z()-.5);var zero=new Vec3(0,0,0);
        var physics=new AuthoritativeMovement.Physics(at,zero,true,false,false,false,null,false);
        return new AuthoritativeMovement.Snapshot(physics,new AuthoritativeMovement.Angles(0,0),
                new AuthoritativeMovement.Profile(mode,AuthoritativeMovement.Abilities.SURVIVAL,AuthoritativeMovement.Posture.ON_FOOT,
                        AuthoritativeMovement.Body.PLAYER),at,at,zero,0,0,0,false,0,true,false);
    }

    private record Case(String name, String before,String soil,String above,boolean ok,String after,String lower,String upper){}
    private static void run(Path dir)throws Exception{
        var disk=new Columns(dir);var rng=new StockLevelRandom(7241);var expectedRng=new calcite.world.WorldgenRandom.Legacy(7241);
        var current=new AtomicReference<>(motion(P,Mode.SURVIVAL));var protectedPos=new AtomicReference<BlockPos>();
        var peer=new ArrayList<byte[]>();var self=new ArrayList<byte[]>();var swings=new ArrayList<byte[]>();
        var finish=new AtomicInteger();
        var stats=new PlayerStatistics(false);var stock=new StockPlayInventoryOwner(null,0,()->true);
        stock.ingress().attach();stock.bindStatistics(stats);stock.withMode(()->current.get().profile().mode());
        var combat=new LivePlayerCombat(new LivePlayerCombat.Fighter(){
            public int entity(){return ENTITY;}public AuthoritativeMovement.Snapshot motion(){return current.get();}public boolean alive(){return true;}
            public boolean mayHarm(LivePlayerCombat.Fighter other){throw new AssertionError();}
            public LivePlayerCombat.Attributes attackAttributes(){throw new AssertionError();}
            public PlayerHurt.Result hurt(float damage){throw new AssertionError();}
            public void damaged(LivePlayerCombat.Fighter source,PlayerAttack.Swing hit,PlayerHurt.Result result){throw new AssertionError();}
        },ignored->Optional.empty());
        var punch=new LivePlayerPunch(ENTITY,stock,new StockPlayVitals(null),combat,swings::add);
        var files=new PlayerSaveFiles(dir.resolve("playerdata"),Clock.systemUTC());var statsFile=new PlayerStatisticsFiles(dir);
        var ref=new LivePlayWorld[1];var refBlocks=new LiveBlockUpdates[1];
        var writes=new ArrayList<String>();
        try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generated");},new Immediate(),false,TICKS,()->0L,BOUNDS);
            var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                new TicketedStockSimulation.Hooks(){public void block(ScheduledBlockTicks.Owned t){} public void fluid(ScheduledBlockTicks.Owned t){}
                    public void save(BlockPos.ChunkPos at,SavedChunkTicks.Queues q,long time){}})){
            var tickets=new ArrayList<TicketSavedData.Restored>();
            for(int z=-1;z<=1;z++)for(int x=-1;x<=1;x++)tickets.add(new TicketSavedData.Restored(new ChunkPos(x,z),new Ticket(Type.PREGEN,33)));
            level.restoreTickets(tickets);
            for(var t:tickets){require(level.startWork(t.position(),true),"load");level.startWork(t.position(),false);}
            level.promoteWaitingBodies();level.settleBetweenTicks();
            var world=new LivePlayWorld(level,false,e->{writes.add(e.block().packedPosition()+":"+e.block().stateId()+":"+ref[0].updateFlags());
                     refBlocks[0].changed(e,ref[0].updateFlags());});
            ref[0]=world;world.bind(sim);var shapes=MovementShapeCatalog.builtin();
            var fluids=new LiveFluidWorld(world,shapes,new LiveFluidWorld.Effects(){
                public void destroyWithDrops(BlockPos at,int limit){throw new AssertionError();}
                public void event(BlockPos at,int id,int data){throw new AssertionError();}
                public void eventFrom(BlockPos at,int id,int data,int except){eq(1505,id);eq(15,data);eq(ENTITY,except);peer.add(PlayDiggingBinding.levelEvent(id,at,data,false));}
                public void sound(BlockPos at,String name){} public void blockChanged(BlockPos at){}
            },rng,1,2,false,false,false);
            var blocks=new LiveBlockUpdates(world,R::blockTypeId,fluids,512);refBlocks[0]=blocks;
            var input=new LiveBlockUseIngress(world,blocks,stock,current::get,()->false,0,32,p->true,p->p.equals(protectedPos.get()),
                box->true,h->{},null,false,shapes,PLAYER);input.withPlayerEntity(ENTITY);
            input.withStockBoneMeal(origin->{eq(current.get().position(),origin);finish.incrementAndGet();},
                (h,send)->punch.feed(h,true,true,send));
            put(world,P.offset(2,0,0),s("glowstone"));
            var cases=List.of(
                new Case("wheat","wheat","farmland","air",true,"wheat[age="+(2+expectedRng.nextInt(4))+"]",null,null),
                new Case("ripe","wheat[age=7]","farmland","air",false,null,null,null),
                new Case("carrot","carrots[age=4]","farmland","air",true,"carrots[age="+Math.min(7,6+expectedRng.nextInt(4))+"]",null,null),
                new Case("potato","potatoes","farmland","air",true,"potatoes[age="+(2+expectedRng.nextInt(4))+"]",null,null),
                new Case("beet","beetroots[age=2]","farmland","air",true,"beetroots[age="+Math.min(3,2+(2+expectedRng.nextInt(4))/3)+"]",null,null),
                new Case("torch","torchflower_crop[age=1]","farmland","air",true,"torchflower",null,null),
                new Case("berry","sweet_berry_bush[age=1]","dirt","air",true,"sweet_berry_bush[age=2]",null,null),
                new Case("cocoa","cocoa[facing=east,age=1]","stone","air",true,"cocoa[facing=east,age=2]",null,null),
                new Case("vine","cave_vines[age=12,berries=false]","air","stone",true,"cave_vines[age=12,berries=true]",null,null),
                new Case("fullvine","cave_vines_plant[berries=true]","air","stone",false,null,null,null),
                new Case("petals","pink_petals[flower_amount=3,facing=east]","dirt","air",true,"pink_petals[flower_amount=4,facing=east]",null,null),
                new Case("flower","wildflowers[flower_amount=1,facing=west]","dirt","air",true,"wildflowers[flower_amount=2,facing=west]",null,null),
                new Case("fullflower","wildflowers[flower_amount=4]","dirt","air",false,null,null,null),
                new Case("prop","mangrove_propagule[age=2,hanging=true,stage=1]","air","mangrove_leaves",true,"mangrove_propagule[age=3,hanging=true,stage=1]",null,null),
                new Case("stage","mangrove_propagule[age=0,hanging=true,stage=0]","air","mangrove_leaves",true,"mangrove_propagule[age=1,hanging=true,stage=0]",null,null),
                new Case("leaves","mangrove_leaves","air","air",true,null,"mangrove_propagule[age=0,hanging=true]",null),
                new Case("roots","rooted_dirt","air","air",true,null,"hanging_roots",null),
                new Case("dry","short_dry_grass","sand","air",true,"tall_dry_grass",null,null),
                new Case("shelf","shelf_mushroom[age=0]","stone","air",true,"shelf_mushroom[age=1]",null,null),
                new Case("sapling","bamboo_sapling","dirt","air",true,"bamboo",null,"bamboo[leaves=small]"),
                new Case("grass","short_grass","dirt","air",true,"tall_grass[half=lower]",null,"tall_grass[half=upper]"),
                new Case("fern","fern","dirt","air",true,"large_fern[half=lower]",null,"large_fern[half=upper]"),
                new Case("pitcher","pitcher_crop[age=2,half=lower]","farmland","air",true,"pitcher_crop[age=3,half=lower]",null,"pitcher_crop[age=3,half=upper]"),
                new Case("darktree","oak_sapling","dirt","air",false,null,null,null),
                new Case("feature","grass_block","dirt","air",false,null,null,null),
                new Case("water","water","stone","air",false,null,null,null));
            int total=0,expectFinish=0,seq=0;
            for(var c:cases){
                ++seq;var hand=seq%2==0?Hand.MAIN:Hand.OFF;int slot=hand==Hand.OFF?45:36;
                boolean creative=seq%3==0;int count=seq%4==0?1:4;
                current.set(motion(P,creative?Mode.CREATIVE:Mode.SURVIVAL));var pair=new Stack(MEAL,count,List.of());
                stock.inventory().setMenuSlot(slot,pair);
                put(world,P,s("air"));put(world,P.offset(0,1,0),s(c.above));put(world,P.offset(0,-1,0),s(c.soil));put(world,P,s(c.before));
                writes.clear();peer.clear();self.clear();swings.clear();punch.reset();var cut=rng.snapshot();
                input.receive(PlayBlockUsePackets.write(new PlayBlockUsePackets.UseItemOn(hand.ordinal(),P.pack(),1,.5f,.75f,.5f,false,false,seq)),self::add,p->true);
                var acks=new ArrayList<byte[]>();input.beginTick(acks::add);eq(1,acks.size());require(Arrays.equals(acks.getFirst(),PlayDiggingBinding.ack(seq)),"ack");
                int want=s(c.after==null?c.before:c.after);
                if(world.state(P).orElseThrow()!=want)throw new AssertionError(c.name+" expected "+R.commandText(want)+" actual "+R.commandText(world.state(P).orElseThrow())+" writes "+writes);
                cold(disk,P,want);
                if(c.lower!=null)cold(disk,P.offset(0,-1,0),s(c.lower));
                if(c.upper!=null)cold(disk,P.offset(0,1,0),s(c.upper));
                if(c.ok){
                    total++;if(count>1)expectFinish++;
                    eq(1,peer.size());eq(1,swings.size());require(Arrays.equals(self.get(0),peer.getFirst()),"requester particle order");
                    require(Arrays.equals(PlayDiggingBinding.levelEvent(1505,P,15,false),peer.getFirst()),"peer particle");require(Arrays.equals(self.get(1),swings.getFirst()),"requester swing order");
                }else{eq(cut,rng.snapshot());eq(0,peer.size());eq(0,swings.size());}
                int left=count-(creative||!c.ok?0:1);eq(left==0?null:new Stack(MEAL,left,List.of()),stock.inventory().menuSlot(slot));
                eq(total,stats.value("minecraft:used","minecraft:bone_meal"));eq(expectFinish,finish.get());
            }
            eq(expectedRng.snapshot(),rng.snapshot());
            // All nine hydrated cells: native growth speed 10, bound 3. A newly ripe
            // stem writes age 7 first, then tests light and fruit, then sets the attached stem.
            put(world,P,s("air"));put(world,P.offset(0,1,0),s("air"));
            for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++)put(world,P.offset(dx,-1,dz),s("farmland[moisture=7]"));
            int born=0,unchanged=0;
            for(int trial=0;trial<40;trial++){
                int seqn=++seq;boolean melon=trial%2==0;String fruit=melon?"melon":"pumpkin";
                for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++)put(world,P.offset(dx,0,dz),s("air"));
                put(world,P,s(fruit+"_stem[age=6]"));
                var hand=melon?Hand.MAIN:Hand.OFF;int slot=melon?36:45;stock.inventory().setMenuSlot(slot,new Stack(MEAL,1,List.of()));
                current.set(motion(P,Mode.SURVIVAL));swings.clear();self.clear();peer.clear();writes.clear();punch.reset();
                expectedRng.nextInt(4);boolean place=expectedRng.nextInt(3)==0;
                String[] directions={"north","east","south","west"};int[] xs={0,1,0,-1},zs={-1,0,1,0};int way=place?expectedRng.nextInt(4):-1;
                input.receive(PlayBlockUsePackets.write(new PlayBlockUsePackets.UseItemOn(hand.ordinal(),P.pack(),1,.5f,.75f,.5f,false,false,seqn)),self::add,p->true);
                int ripe=s(fruit+"_stem[age=7]");String initial=P.pack()+":"+ripe+":2";
                if(place){born++;var there=P.offset(xs[way],0,zs[way]);int attached=s("attached_"+fruit+"_stem[facing="+directions[way]+"]");
                    eq(List.of(initial,there.pack()+":"+s(fruit)+":3",P.pack()+":"+attached+":3"),writes);cold(disk,there,s(fruit));cold(disk,P,attached);
                }else{eq(List.of(initial),writes);cold(disk,P,ripe);}
                total++;eq(expectedRng.snapshot(),rng.snapshot());eq(null,stock.inventory().menuSlot(slot));
                eq(1,peer.size());eq(1,swings.size());
            }
            require(born>0&&born<40,"must exercise both outcomes");
            for(int i=0;i<24;i++){
                put(world,P,s("beetroots[age=0]"));stock.inventory().setMenuSlot(36,new Stack(MEAL,1,List.of()));
                int next=(2+expectedRng.nextInt(4))/3;writes.clear();punch.reset();self.clear();swings.clear();peer.clear();
                input.receive(PlayBlockUsePackets.write(new PlayBlockUsePackets.UseItemOn(0,P.pack(),1,.5f,.75f,.5f,false,false,++seq)),self::add,p->true);
                if(next==0){unchanged++;eq(List.of(),writes);}
                cold(disk,P,s("beetroots[age="+next+"]"));eq(null,stock.held());eq(1,peer.size());eq(expectedRng.snapshot(),rng.snapshot());total++;
            }
            require(unchanged>0,"beet no-op not covered");
            // A refused write cannot claim a success, advance the RNG, or consume.
            for(boolean child:new boolean[]{false,true}){
                put(world,P,s(child?"rooted_dirt":"wheat"));if(child)put(world,P.offset(0,-1,0),s("air"));
                protectedPos.set(child?P.offset(0,-1,0):P);var stack=new Stack(MEAL,2,List.of());stock.inventory().setMenuSlot(36,stack);
                var cut=rng.snapshot();self.clear();swings.clear();peer.clear();
                input.receive(PlayBlockUsePackets.write(new PlayBlockUsePackets.UseItemOn(0,P.pack(),1,.5f,.75f,.5f,false,false,++seq)),self::add,p->true);
                eq(cut,rng.snapshot());eq(stack,stock.held());eq(0,peer.size());eq(0,swings.size());protectedPos.set(null);
            }
            System.out.println("40 ripe stem attempts, "+born+" ordered fruit births; 24 beet attempts, "+unchanged+" accepted no-changes; 2 protected refusals");
            files.save(PLAYER,StockPlayerSlots.write(new CompoundTag(Map.of("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION))),stock.inventory(),stock.selected()));
            statsFile.save(PLAYER,stats);var coldStock=new StockPlayInventoryOwner(files.load(PLAYER).orElseThrow().data(),0,()->true);
            eq(stock.held(),coldStock.held());eq(stock.inventory().menuSlot(45),coldStock.inventory().menuSlot(45));eq(total,statsFile.load(PLAYER,false).orElseThrow().value("minecraft:used","minecraft:bone_meal"));
            System.out.println((cases.size()+66)+" physical UseItemOn cases, "+total+" successful; both hands, creative, requester/peer events and swings, cold terrain/inventory/statistics");
        }
    }
    public static void main(String[] args)throws Exception{
        Path tmp=Files.createTempDirectory("stock-bone-meal-");
        try{run(tmp);}finally{try(var paths=Files.walk(tmp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    private static final class Columns implements TicketedStockChunks.Storage {
        private final Path dir;
        Columns(Path dir){this.dir=dir;}
        Optional<ChunkNbtDocument> read(ChunkPos p)throws IOException{
            try(var f=AnvilRegionFile.openReadOnly(dir,p.regionX(),p.regionZ())){return ChunkNbtDocument.readFrom(f,p);}
            catch(NoSuchFileException missing){return Optional.empty();}
        }
        void write(ChunkNbtDocument doc)throws IOException{
            var p=doc.position();
            try(var f=AnvilRegionFile.open(dir,p.regionX(),p.regionZ(),true)){doc.writeTo(f,AnvilCompression.DEFLATE,1);}
        }
        public Optional<FreshStockLighting.Full> load(ChunkPos p)throws IOException{
            var doc=read(p).orElse(null);
            if(doc==null){
                doc=ChunkNbtDocument.createFull(p,0).withSection(ChunkSectionNbt.create(0)
                        .withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),
                            new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0)));
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
                doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            var decoded=SavedChunkFeed.decodeStock(doc,BOUNDS);
            return Optional.of(new FreshStockLighting.Full(decoded.packet(),EMPTY,doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean ok)throws IOException{
            require(ok.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"physical owner compare-and-save");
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
