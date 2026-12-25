package calcite.runtime;

import calcite.game.*;
import calcite.game.FlowingFluid.*;
import calcite.wire.NbtCodec.*;
import calcite.world.ChunkPos;
import calcite.world.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.*;

public final class ResidentWaterFallTest {
    private static final ChunkPos COLUMN=new ChunkPos(0,0);
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final double[][] MOVES={
        {.5,3.625,.5,.5,3.5,.5},{.5,3.5,.5,.5,3.3,.5},{.5,1.2,.5,3.5,1.1,3.5},
        {.5,1.2,.5,3.5,1.1,4.5},{3.5,1.2,3.5,-1.5,-1.3,-1.5},{3.5,.4,3.5,3.5,.4,3.5},
        {.5,20.2,.5,4.5,-.4,4.5},{3.5,.5,3.5,20.5,4,-1.5},{.5,3.44444445,.5,.5,3.44444444,.5}
    };
    private static final class Cell implements FluidCurrents.Blocks{
        calcite.game.BlockPos wet;
        int family=1;
        public int state(calcite.game.BlockPos at){return at.equals(wet)?family:0;}
        public Liquid fluid(int id){return new Liquid(id,id==0?0:4,false);}
        public int emptyFluid(){return 0;}
        public boolean water(int f){return f==1;}
        public boolean lava(int f){return f==2;}
        public boolean loaded(int x,int z,int y){return true;}
        public boolean hasFluidSections(int x,int z,int from,int to){return true;}
        public boolean swimmable(int f){return f==1;}
        public boolean fluidFlowBlocker(int id){return false;}
        public boolean ice(int id){return false;}
        public boolean sturdy(int id,calcite.game.BlockPos p,Direction face){return false;}
    }
    private static void nativeVectors()throws Exception{
        var expected=new HashSet<String>();
        try(var in=Objects.requireNonNull(ResidentWaterFallTest.class.getResourceAsStream("resident-water-sweep-26.4.1.tsv"))){
            new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().filter(s->!s.startsWith("#")).forEach(expected::add);
        }
        var cells=new Cell();var failures=new ArrayList<String>();
        for(int i=0;i<MOVES.length;i++){
            var m=MOVES[i];double half=.9F/2;
            var b=new Aabb(m[0]-half,m[1],m[2]-half,m[0]+half,m[1]+1.4F,m[2]+half);
            var delta=new Vec3(m[3]-m[0],m[4]-m[1],m[5]-m[2]);
            for(int x=-2;x<6;x++)for(int y=-2;y<6;y++)for(int z=-2;z<6;z++){
                cells.wet=new calcite.game.BlockPos(x,y,z);
                String key=i+" "+x+" "+y+" "+z;
                if(ResidentFallContact.touchesWater(cells,b,delta,delta)!=expected.contains(key))failures.add(key);
            }
        }
        if(!failures.isEmpty())throw new AssertionError("native contact differences "+failures);
        var feet=new Aabb(.1,.25,.1,.9,1.65,.9);var down=new Vec3(0,-.125,0);
        cells.wet=new calcite.game.BlockPos(0,0,0);
        same(ResidentFallContact.after(cells,feet,down,down,4,false).pendingDistance(),0);
        cells.family=2;
        same(ResidentFallContact.after(cells,feet,down,down,4,false).pendingDistance(),2.0625);
        cells.family=0;
        same(ResidentFallContact.after(cells,feet,down,down,4,false).pendingDistance(),4.125);
        same(ResidentFallContact.after(cells,feet,down,down,4,true).pendingDistance(),0);
    }
    static TicketedStockLevel level(int state){return level(state,0);}
    private static TicketedStockLevel level(int state,int floor){
        return TicketedStockReadinessTest.level(new TicketedStockChunks.Storage(){
            final Map<ChunkPos,ChunkNbtDocument> docs=new HashMap<>();
            public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean permit){
                if(!permit.get()||!docs.replace(p,before,after))throw new AssertionError("unexpected chunk save");
            }
            public Optional<FreshStockLighting.Full> load(ChunkPos pos)throws java.io.IOException{
                var initial=ChunkNbtDocument.createFull(pos,-4);
                var fields=new LinkedHashMap<>(initial.tag().children());fields.put("isLightOn",new ByteTag((byte)1));
                var doc=initial.withTag(new CompoundTag(fields));
                if(pos.equals(COLUMN)&&state!=0){
                    var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
                    palette.set(8,0,8,state);
                    doc=doc.withSection(ChunkSectionNbt.create(4).withPalette(palette.kind(),REG.blockStates(),palette));
                }
                if(pos.equals(COLUMN)&&floor!=0){
                    var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
                    palette.set(8,15,8,floor);
                    doc=doc.withSection(ChunkSectionNbt.create(3).withPalette(palette.kind(),REG.blockStates(),palette));
                }
                var prev=docs.putIfAbsent(pos,doc);if(prev!=null)doc=prev;
                var column=SavedChunkFeed.decodeStock(doc,new SavedChunkFeed.Dimension(-64,24,true));
                return Optional.of(new FreshStockLighting.Full(column.packet(),new SavedChunkTicks.Queues(List.of(),List.of()),doc));
            }
            public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos pos,FreshStockLighting.Generated data,AtomicBoolean permit){
                throw new AssertionError("unexpected generation");
            }
        });
    }
    static LiveItemEntities residents(TicketedStockLevel level,ItemEntityAnvil store,boolean drops)throws Exception{
        return residents(level,store,drops,at->{});
    }
    private static LiveItemEntities residents(TicketedStockLevel level,ItemEntityAnvil store,boolean drops,
                                             java.util.function.Consumer<Vec3> honey)throws Exception{
        return residents(level,store,drops,honey,()->{});
    }
    private static LiveItemEntities residents(TicketedStockLevel level,ItemEntityAnvil store,boolean drops,
                                             java.util.function.Consumer<Vec3> honey,Runnable farmlandDraw)throws Exception{
        var shapes=MovementShapeCatalog.builtin();var play=new LivePlayWorld(level,true,e->{});
        var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
            public void destroyWithDrops(calcite.game.BlockPos p,int limit){throw new AssertionError();}
            public void event(calcite.game.BlockPos p,int id,int data){throw new AssertionError();}
            public void sound(calcite.game.BlockPos p,String id){throw new AssertionError();}
            public void blockChanged(calcite.game.BlockPos p){throw new AssertionError();}
        },new Random(1),1,2,false,true,true);
        var physics=new LiveItemPhysics(level,shapes,-64,320,play,true,drops);physics.residentFluids(new LiveFluidCurrents(play,fluids));
        physics.honeySound(honey);
        physics.farmlandDraw(farmlandDraw);
        var owner=new LiveItemEntities(physics,store,new AtomicInteger()::incrementAndGet,UUID::randomUUID);
        owner.activate(COLUMN);return owner;
    }
    private static ListTag vector(double x,double y,double z){
        return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));
    }
    private static double savedFall(ItemEntityAnvil store)throws Exception{
        return ((DoubleTag)store.read(COLUMN).entities().getFirst().children().get("fall_distance")).value();
    }
    private static void same(double got,double expected){
        if(Double.doubleToRawLongBits(got)!=Double.doubleToRawLongBits(expected))throw new AssertionError(got+" != "+expected);
    }
    private static void stock()throws Exception{
        var root=Files.createTempDirectory("resident-flowing-water");
        try{
            var store=new ItemEntityAnvil(root);
            var row=new CompoundTag(Map.of("id",new StringTag("minecraft:cow"),"UUID",LiveItemEntities.uuidTag(new UUID(0,47)),
                    "Pos",vector(8.5,65,8.5),"Motion",vector(0,-.4,0),"NoGravity",new ByteTag((byte)1),
                    "fall_distance",new FloatTag(4.5F)));
            store.initializeIfAbsent(COLUMN,List.of(row),0,()->{});
            double entered;
            try(var level=level(REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:water"),"properties",new CompoundTag(Map.of("level",new StringTag("4")))))));var hold=level.holdSpawn(COLUMN)){
                level.settleBetweenTicks();level.startWork(COLUMN,true);level.startWork(COLUMN,false);
                var owner=residents(level,store,true);
                owner.tick(List.of(COLUMN),1,2);owner.flush(1,()->{});
                double y=owner.mobViews().getFirst().position().y();
                if(y<=64+(double)(4F/9F))throw new AssertionError("must start above the flowing surface");
                same(savedFall(store),4.5+(65-y));
                owner.tick(List.of(COLUMN),2,2);owner.flush(2,()->{});
                entered=owner.mobViews().getFirst().position().y();
                if(entered>=64+(double)(4F/9F))throw new AssertionError("did not cross the surface: "+entered);
                same(savedFall(store),0);
            }
            try(var level=level(0);var hold=level.holdSpawn(COLUMN)){
                level.settleBetweenTicks();level.startWork(COLUMN,true);level.startWork(COLUMN,false);
                store=new ItemEntityAnvil(root);var owner=residents(level,store,true);
                same(owner.mobViews().getFirst().position().y(),entered);
                owner.tick(List.of(COLUMN),3,2);owner.flush(3,()->{});
                double dy=entered-owner.mobViews().getFirst().position().y();
                if(!(dy>0))throw new AssertionError("expected dry fall after reopen");
                same(savedFall(store),dy);
            }
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
    private static void looseItem(boolean wet,boolean silent,String floor)throws Exception{
        var root=Files.createTempDirectory("item-shallow-contact");
        try{
            var store=new ItemEntityAnvil(root);
            var item=new CompoundTag(Map.of("id",new StringTag("minecraft:stone"),"count",new IntTag(1)));
            var row=new CompoundTag(Map.of("id",new StringTag("minecraft:item"),"UUID",LiveItemEntities.uuidTag(new UUID(0,48)),
                    "Item",item,"Pos",vector(8.5,65.715,8.5),"Motion",vector(0,-.9,0),"NoGravity",new ByteTag((byte)1),
                    "Silent",new ByteTag((byte)(silent?1:0)),"fall_distance",new FloatTag(3.125F)));
            int water=REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:water"),
                    "properties",new CompoundTag(Map.of("level",new StringTag("7"))))));
            int support=REG.blockStates().decode(new StringTag("minecraft:"+floor));
            store.initializeIfAbsent(COLUMN,List.of(row),0,()->{});
            for(int t=1;t<=2;t++)try(var level=level(wet?water:0,support);var hold=level.holdSpawn(COLUMN)){
                level.settleBetweenTicks();level.startWork(COLUMN,true);level.startWork(COLUMN,false);
                var publications=new LiveBlockPublications();
                var owner=residents(level,store,true,at->publications.itemHoneySound("minecraft:overworld",at,17));
                var viewer=new Vec3(8,65,7);var tracker=new LiveItemTracker(1,64);
                tracker.refresh(owner.views(),viewer,p->true);
                owner.tick(List.of(COLUMN),t,2);owner.flush(t,()->{});
                var after=owner.views().getFirst();
                var frames=tracker.refresh(owner.views(),viewer,p->true);
                var honeyPacket=calcite.wire.PlayJoinBootstrap.writeEntityEvent(new calcite.wire.PlayJoinBootstrap.EntityEvent(after.entity(),(byte)54));
                long count=frames.stream().filter(f->Arrays.equals(f,honeyPacket)).count();
                var sounds=publications.drain();
                if(t==1){
                    if(after.onGround()||count!=0||!sounds.isEmpty())throw new AssertionError("early landing");
                    same(savedFall(store),3.125+(65.715-after.position().y()));
                }else{
                    if(!after.onGround())throw new AssertionError("missed shallow trench floor "+after.position());
                    same(savedFall(store),0);
                    boolean expect=!wet&&floor.equals("honey_block");
                    if(count!=(expect?1:0)||sounds.size()!=(expect&&!silent?1:0))throw new AssertionError("landing effects "+wet+" "+floor);
                    if(!sounds.isEmpty()){
                        var sound=(calcite.wire.PlaySoundPackets.At)calcite.wire.PlaySoundPackets.decode(sounds.getFirst().body());
                        if(sound.source()!=calcite.wire.PlaySoundPackets.Source.AMBIENT||sound.seed()!=17||sound.volume()!=1||sound.pitch()!=1
                                ||!sound.position().equals(calcite.wire.PlaySoundPackets.Position.fromBlocks(8.5,63.9375,8.5)))throw new AssertionError(sound);
                    }
                    if(!tracker.refresh(owner.views(),viewer,p->true).isEmpty())throw new AssertionError("duplicate honey event");
                    var late=new LiveItemTracker(1,64);
                    if(late.refresh(owner.views(),viewer,p->true).stream().anyMatch(f->Arrays.equals(f,honeyPacket)))throw new AssertionError("late event");
                }
            }
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
    private static final class Draws extends Random{
        int floats;
        Draws(long seed){super(seed);}
        @Override public float nextFloat(){floats++;return super.nextFloat();}
    }
    /** CAL-3046: the nonliving body's fall is settled even when its own movement is skipped. */
    private static void landingDraw(String name,int moisture,double pending,boolean resting,boolean wet)throws Exception{
        var root=Files.createTempDirectory("resident-land-draw");
        try{
            int state=name.equals("farmland")?REG.blockStates().decode(new CompoundTag(Map.of(
                    "id",new StringTag("minecraft:farmland"),"properties",new CompoundTag(Map.of(
                    "moisture",new StringTag(""+moisture)))))):REG.blockStates().decode(new StringTag("minecraft:"+name));
            int water=REG.blockStates().decode(new StringTag("minecraft:water"));
            double at=name.equals("stone")?64:63.9375;
            var row=new CompoundTag(Map.of("id",new StringTag("minecraft:item"),"UUID",LiveItemEntities.uuidTag(new UUID(0,3046)),
                    "Item",new CompoundTag(Map.of("id",new StringTag("minecraft:stone"),"count",new IntTag(1))),
                    "Pos",vector(8.5,at+(resting?0:.125),8.5),"Motion",vector(0,resting?0:-.5,0),
                    "NoGravity",new ByteTag((byte)1),"OnGround",new ByteTag((byte)(resting?1:0)),
                    "fall_distance",new DoubleTag(pending)));
            var store=new ItemEntityAnvil(root);store.initializeIfAbsent(COLUMN,List.of(row),0,()->{});
            var random=new Draws(3046);
            var expected=new Random(3046);expected.nextInt(); // bindRandomTicks reserves blockRandom.
            var effects=new AtomicInteger();
            try(var level=level(wet?water:0,state);var hold=level.holdSpawn(COLUMN);
                var simulation=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),
                         SavedWorldClocks.load(Optional.empty()),new TicketedStockSimulation.Hooks(){
                    public void block(ScheduledBlockTicks.Owned tick){throw new AssertionError(tick);}
                    public void fluid(ScheduledBlockTicks.Owned tick){throw new AssertionError(tick);}
                    public void save(calcite.game.BlockPos.ChunkPos chunk,SavedChunkTicks.Queues queues,long time){throw new AssertionError(chunk);}
                })){
                level.settleBetweenTicks();level.startWork(COLUMN,true);level.startWork(COLUMN,false);
                simulation.bindRandomTicks(()->0,random);
                var owner=residents(level,store,true,p->effects.incrementAndGet(),simulation::drawFarmlandFall);
                if(owner.views().getFirst().entity()!=1)throw new AssertionError("first resting turn not selected");
                owner.tick(List.of(COLUMN),1,2);owner.flush(1,()->{});
                var view=owner.views().getFirst();
                same(savedFall(store),0);
                same(view.position().y(),at);
                if(!view.onGround())throw new AssertionError("did not land "+name);
                boolean landed=!wet&&(!resting||pending>0);
                int count=landed&&name.equals("farmland")?1:0;
                int honey=landed&&name.equals("honey_block")?1:0;
                if(random.floats!=count||effects.get()!=honey||view.honeyLandings()!=honey)
                    throw new AssertionError(name+" resting="+resting+" wet="+wet+" pending="+pending+
                        " draws "+random.floats+" honey "+effects+" expected "+count+"/"+honey);
                if(level.block(new calcite.game.BlockPos(8,63,8)).orElseThrow()!=state)throw new AssertionError("nonliving trampled");
                for(int tick=2;tick<=5;tick++)owner.tick(List.of(COLUMN),tick,2);
                owner.flush(5,()->{});owner.unload(COLUMN);owner.activate(COLUMN);
                owner.tick(List.of(COLUMN),6,2);owner.flush(6,()->{});
                same(savedFall(store),0);
                if(random.floats!=count||effects.get()!=honey)throw new AssertionError("duplicated settled landing");
                if(count==1)expected.nextFloat();
                if(random.nextLong()!=expected.nextLong())throw new AssertionError("level RNG diverged");
            }
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
    private static void orbLandingDraw(String name,int moisture,double prior,boolean twoTurns,boolean wet)throws Exception{
        orbLandingDraw(name,moisture,prior,twoTurns,wet,false);
    }
    private static void orbLandingDraw(String name,int moisture,double prior,boolean twoTurns,boolean wet,boolean silent)throws Exception{
        var root=Files.createTempDirectory("resident-orb-land-draw");
        try{
            int state=name.equals("farmland")?REG.blockStates().decode(new CompoundTag(Map.of(
                    "id",new StringTag("minecraft:farmland"),"properties",new CompoundTag(Map.of(
                    "moisture",new StringTag(""+moisture)))))):REG.blockStates().decode(new StringTag("minecraft:"+name));
            int water=REG.blockStates().decode(new StringTag("minecraft:water"));
            double at=name.equals("stone")?64:63.9375;
            double start=at+(twoTurns?.375:0);
            var row=new CompoundTag(Map.of("id",new StringTag("minecraft:experience_orb"),
                    "UUID",LiveItemEntities.uuidTag(new UUID(0,3046)),"Value",new ShortTag((short)5),
                    "Pos",vector(8.5,start,8.5),"Motion",vector(0,-.25,0),
                    "NoGravity",new ByteTag((byte)1),"OnGround",new ByteTag((byte)(twoTurns?0:1)),
                    "Silent",new ByteTag((byte)(silent?1:0)),"fall_distance",new DoubleTag(prior)));
            var store=new ItemEntityAnvil(root);store.initializeIfAbsent(COLUMN,List.of(row),0,()->{});
            var random=new Draws(3046);var expected=new Random(3046);expected.nextInt();
            try(var level=level(wet?water:0,state);var hold=level.holdSpawn(COLUMN);
                var simulation=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),
                         SavedWorldClocks.load(Optional.empty()),new TicketedStockSimulation.Hooks(){
                    public void block(ScheduledBlockTicks.Owned tick){throw new AssertionError(tick);}
                    public void fluid(ScheduledBlockTicks.Owned tick){throw new AssertionError(tick);}
                    public void save(calcite.game.BlockPos.ChunkPos chunk,SavedChunkTicks.Queues queues,long time){throw new AssertionError(chunk);}
                })){
                level.settleBetweenTicks();level.startWork(COLUMN,true);level.startWork(COLUMN,false);
                simulation.bindRandomTicks(()->0,random);
                var publications=new LiveBlockPublications();
                var owner=residents(level,store,true,p->publications.itemHoneySound("minecraft:overworld",p,17),simulation::drawFarmlandFall);
                var tracker=new LiveOrbTracker(1);var observer=new Vec3(8,65,8);
                tracker.refresh(owner.orbViews(),owner.orbCollections(),observer,p->true);
                int tick=1;
                owner.tick(List.of(COLUMN),tick,2);owner.flush(tick,()->{});
                var view=owner.orbViews().getFirst();
                if(twoTurns){
                    if(view.ground()||random.floats!=0)throw new AssertionError("early orb landing "+view);
                    same(view.position().y(),at+.125);same(savedFall(store),prior+.25);
                    // Reload while airborne; the pending distance is a physical Anvil field.
                    owner.unload(COLUMN);owner.activate(COLUMN);
                    owner.tick(List.of(COLUMN),++tick,2);owner.flush(tick,()->{});
                    view=owner.orbViews().getFirst();
                }
                same(view.position().y(),at);
                same(savedFall(store),0);
                if(!view.ground())throw new AssertionError("orb did not land "+view);
                int draws=!wet&&(prior>0||twoTurns)&&name.equals("farmland")?1:0;
                if(random.floats!=draws)throw new AssertionError(name+" wanted "+draws+" orb draws, got "+random.floats);
                if(level.block(new calcite.game.BlockPos(8,63,8)).orElseThrow()!=state)throw new AssertionError("orb trampled farmland");
                var honeyPacket=calcite.wire.PlayJoinBootstrap.writeEntityEvent(new calcite.wire.PlayJoinBootstrap.EntityEvent(view.entity(),(byte)54));
                int honey=!wet&&prior>0&&name.equals("honey_block")?1:0;
                if(view.honeyLandings()!=honey)throw new AssertionError("orb honey event count");
                var frames=tracker.refresh(owner.orbViews(),owner.orbCollections(),observer,p->true);
                if(frames.stream().filter(packet->Arrays.equals(packet,honeyPacket)).count()!=honey)
                    throw new AssertionError("missing/duplicate paired orb honey event");
                var sounds=publications.drain();
                if(sounds.size()!=(silent?0:honey))throw new AssertionError("orb sound count "+sounds);
                if(!sounds.isEmpty()){
                    var sound=(calcite.wire.PlaySoundPackets.At)calcite.wire.PlaySoundPackets.decode(sounds.getFirst().body());
                    if(sound.source()!=calcite.wire.PlaySoundPackets.Source.AMBIENT||sound.seed()!=17||sound.volume()!=1||sound.pitch()!=1
                            ||!sound.position().equals(calcite.wire.PlaySoundPackets.Position.fromBlocks(8.5,at,8.5)))throw new AssertionError(sound);
                    var expectedSound=new calcite.wire.PlaySoundPackets.At(new calcite.wire.PlaySoundPackets.Registered(
                            calcite.wire.ScalarItemStacks.builtin().stockSoundId("minecraft:block.honey_block.slide")),
                            calcite.wire.PlaySoundPackets.Source.AMBIENT,calcite.wire.PlaySoundPackets.Position.fromBlocks(8.5,at,8.5),1,1,17);
                    if(!Arrays.equals(expectedSound.encode(),sounds.getFirst().body()))throw new AssertionError("orb sound bytes");
                }
                if(tracker.refresh(owner.orbViews(),owner.orbCollections(),observer,p->true).stream().anyMatch(p->Arrays.equals(p,honeyPacket)))
                    throw new AssertionError("duplicate orb honey event");
                var late=new LiveOrbTracker(1);
                if(late.refresh(owner.orbViews(),owner.orbCollections(),observer,p->true).stream().anyMatch(p->Arrays.equals(p,honeyPacket)))
                    throw new AssertionError("late paired viewer replayed honey event");
                // Bounce has a nonnegative Y velocity, and no gravity can start a second fall.
                owner.unload(COLUMN);owner.activate(COLUMN);
                for(int until=tick+4;tick<until;){owner.tick(List.of(COLUMN),++tick,2);}
                owner.flush(tick,()->{});same(savedFall(store),0);
                if(random.floats!=draws||!publications.drain().isEmpty())throw new AssertionError("duplicate orb draw/sound");
                var newView=owner.orbViews().getFirst();
                var reopenedPacket=calcite.wire.PlayJoinBootstrap.writeEntityEvent(new calcite.wire.PlayJoinBootstrap.EntityEvent(newView.entity(),(byte)54));
                if(tracker.refresh(owner.orbViews(),owner.orbCollections(),observer,p->true).stream().anyMatch(p->Arrays.equals(p,reopenedPacket)))
                    throw new AssertionError("reopened orb replayed honey event");
                if(draws==1)expected.nextFloat();
                if(random.nextLong()!=expected.nextLong())throw new AssertionError("orb level RNG mismatch");
            }
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
    public static void main(String[] args)throws Exception{
        nativeVectors();stock();
        for(var floor:List.of("stone","honey_block"))for(boolean wet:List.of(false,true))for(boolean silent:List.of(false,true))
            looseItem(wet,silent,floor);
        for(int moisture=0;moisture<=7;moisture++){
            landingDraw("farmland",moisture,4.25,true,false);
            landingDraw("farmland",moisture,.1,false,false);
        }
        landingDraw("farmland",7,0,true,false);
        landingDraw("farmland",0,4.25,true,true);
        landingDraw("stone",0,4.25,true,false);
        landingDraw("stone",0,4.25,false,false);
        landingDraw("honey_block",0,4.25,true,false);
        landingDraw("honey_block",0,4.25,false,false);
        System.out.println("8 saved item falls across reopen: shallow water, dry honey, stone, silent and paired event 54");
        System.out.println("22 CAL-3046 item landings: all moisture states, positive small fall, zero and water reset, stone/honey, same level RNG, Anvil reopen and one-shot settlement");
        for(int moisture=0;moisture<=7;moisture++){
            orbLandingDraw("farmland",moisture,4.25,false,false);
            orbLandingDraw("farmland",moisture,0,true,false);
        }
        orbLandingDraw("farmland",0,0,false,false);
        orbLandingDraw("farmland",7,4.25,false,true);
        orbLandingDraw("stone",0,4.25,false,false);
        orbLandingDraw("stone",0,0,true,false);
        System.out.println("20 CAL-3046 orb landings: exact airborne fall NBT, dry/wet and all farmland states, one level draw, no trample or duplicate on reload");
        orbLandingDraw("honey_block",0,4.25,false,false,false);
        orbLandingDraw("honey_block",0,4.25,false,false,true);
        orbLandingDraw("honey_block",0,0,false,false,false);
        orbLandingDraw("honey_block",0,4.25,false,true,false);
        System.out.println("4 additional orb honey landings: 54/event, exact ambient slide sound bytes, silent/wet/zero, no replay to new pair or after reopen");
    }
}
