package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

import static calcite.runtime.StockInsideReadOrderTest.check;
import static calcite.runtime.StockPlayerAirTravelTest.*;

public final class StockPlayerSurfaceBubbleTest {
    static final String DIM="minecraft:overworld";
    static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    static final double[][] INITIAL={{7.85,0,.125,0},{8.05,0,-.2,0},{7.85,.012,.1,0},
            {7.85,.012,-.28,0},{7.95,.04,-.125,.003},{8.05,-.012,.125,.006}};
    static int water(int level){
        return REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:water"),
                "properties",new CompoundTag(Map.of("level",new StringTag(Integer.toString(level)))))));
    }
    static final class Store implements TicketedStockChunks.Storage{
        final StockInsideReadOrderTest.Store original;
        Store(Path root,StockWorldGeneration gen)throws IOException{original=new StockInsideReadOrderTest.Store(root,gen);}
        public Optional<FreshStockLighting.Full> load(ChunkPos c)throws IOException{return original.load(c);}
        byte[] raw(ChunkPos c)throws IOException{return original.raw(c);}
        public void save(ChunkPos c,ChunkNbtDocument old,ChunkNbtDocument next,AtomicBoolean permit)throws IOException{
            try(var r=AnvilRegionFile.open(original.dir,c.regionX(),c.regionZ(),true)){
                check(permit.get()&&Arrays.equals(old.bytes(),ChunkNbtDocument.readFrom(r,c).orElseThrow().bytes()),"current physical water terrain");
                next.writeTo(r,AnvilCompression.DEFLATE,2);
            }
        }
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated g,AtomicBoolean permit){throw new AssertionError("no generation");}
    }
    static String soundRow(LiveBlockPublications.Packet packet,StockPlayerTravel.Step receipt)throws Exception{
        check(packet.except()==1&&packet.radius()==16,"real self-excluded player water sound");
        check(LiveBlockPublications.packetsFor(List.of(packet),1,(d,c,l)->true,(d,p,r)->true).isEmpty(),"no packet to self");
        var s=(PlaySoundPackets.At)PlaySoundPackets.decode(packet.body());
        check(s.holder().equals(new PlaySoundPackets.Registered(ScalarItemStacks.builtin().stockSoundId(receipt.sound()))),"actual stock player sound ID");
        return receipt.sound().substring("minecraft:".length())+","+s.source().ordinal()+","+
                Integer.toUnsignedString(Float.floatToRawIntBits(s.volume()))+","+Integer.toUnsignedString(Float.floatToRawIntBits(s.pitch()))+
                ","+s.position().eighthX()+","+s.position().eighthY()+","+s.position().eighthZ()+","+s.seed();
    }
    static int bubble(boolean drag){
        return REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:bubble_column"),
                "properties",new CompoundTag(Map.of("drag",new StringTag(Boolean.toString(drag)))))));
    }
    static void pool(LivePlayWorld world,int col,int scene,int stage)throws Exception{
        int top=stage==1?80:scene==2||scene==3?76:75;
        for(int z=5;z<=11;z++)for(int y=74;y<=80;y++)for(int x=5;x<=11;x++){
            boolean here=stage==2&&(x==7||x==8)&&(scene!=4||x==8)&&(y==top||(scene==2||scene==3)&&y==75);
            boolean drag=scene==1||scene==3||scene==5&&x==7;
            int state=stage==0||y>top?0:here?bubble(drag):water(x>=9&&scene==4?3:0);
            var pos=new BlockPos(x-col*16,y,z);
            if(world.state(pos).orElseThrow()!=state)check(world.replace(pos,state,3).isPresent(),"actual held surface transition "+pos);
        }
        world.flush();check(world.stablePassiveSupport(),"actual held fluid edit");
    }
    static boolean active(int turn){return turn>=3&&turn<=6;}
    static boolean buries(int scene,int turn){return (scene==2||scene==3)&&turn>=3;}
    static String hex(byte[] p){return HexFormat.of().formatHex(p);}
    static TicketedStockSimulation.Hooks noSimulationWork(){
        return new TicketedStockSimulation.Hooks(){
            public void block(ScheduledBlockTicks.Owned t){throw new AssertionError("source-only player phase");}
            public void fluid(ScheduledBlockTicks.Owned t){throw new AssertionError("source-only player phase");}
            public void save(calcite.game.BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long time){throw new AssertionError("no scheduled simulation work");}
        };
    }
    public static void main(String[] args)throws Exception{
        boolean emit=args.length>0;List<String> nativeRows=List.of();
        if(!emit)try(var in=Objects.requireNonNull(StockPlayerSurfaceBubbleTest.class.getResourceAsStream("stock-player-surface-bubble-source.tsv"))){
            nativeRows=new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().toList();
        }
        var root=Files.createTempDirectory("stock-player-surface-bubble");var assets=Path.of(System.getenv("CALCITE_TEST_PLAY_ASSETS"));
        int rows=0,splashes=0,swims=0,views=0,issued=0,underwater=0,controls=0,meanCases=0,breathing=0,bubbleTurns=0,swimPose=0,surfacePackets=0,quietAudienceDraws=0;
        try{
            var store=new Store(root.resolve("terrain"),gen(assets));
            var shapes=MovementShapeCatalog.builtin();
            try(var level=new TicketedStockLevel(4,1,store,store.original.gen,new StockInsideReadOrderTest.Immediate(),true,
                    StockInsideReadOrderTest.TICKS,()->0L,StockInsideReadOrderTest.BOUNDS);var hold=level.holdSpawn(new ChunkPos(0,0));
                var simulation=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),noSimulationWork())){
                var cols=new ArrayList<ChunkPos>();
                for(int x=-2;x<=1;x++)for(int z=-1;z<=1;z++)cols.add(new ChunkPos(x,z));
                level.restoreTickets(cols.stream().map(c->new TicketSavedData.Restored(c,new ChunkTickets.Ticket(ChunkTickets.Type.ENDER_PEARL,31))).toList());
                for(var c:cols)StockLocalBlockCommandOwnerTest.load(level,c);
                level.promoteWaitingBodies();level.settleBetweenTicks();level.bindStockPlayerRain(()->false,(p,r)->false);
                var world=new LivePlayWorld(level,true,e->{});
                var fluids=new LiveFluidWorld(world,shapes,new LiveFluidWorld.Effects(){
                    public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
                    public void event(BlockPos p,int id,int v){throw new AssertionError();}
                    public void sound(BlockPos p,String key){throw new AssertionError();}
                    public void blockChanged(BlockPos p){throw new AssertionError();}
                },new Random(0),1,2,false,true,true);
                var cells=new LiveFluidCurrents(world,fluids);
                var disk=new ItemEntityAnvil(root.resolve("entities"));
                for(var c:cols)disk.initializeIfAbsent(c,List.of(),0,()->{});
                var items=new LiveItemEntities(new LiveItemPhysics(level,shapes,-64,320),disk,
                        ()->{throw new AssertionError("no actor admission");},()->{throw new AssertionError("no actor UUID");});
                for(var c:cols)items.activate(c);
                var files=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
                int loads=store.original.loads;
                for(int scene=0;scene<INITIAL.length;scene++)for(int col=0;col<2;col++){
                    var q=INITIAL[scene];var at=new Vec3(q[0]-16*col,75.25,8.5);
                    var nbt=StockPlayerGroundTravelTest.saved(new Vec3(q[1],q[2],q[3]),false);
                    var player=body(level,at,nbt);var vitals=new StockPlayVitals(nbt);var inv=emptyInventory();
                    var random=new StockPlayerRandom(StockPlayerRandom.construct(scene*2L+col).state());
                    var binding=new PlayMotionBinding(player,()->AuthoritativeMovement.Rules.DEFAULT,()->true);
                    var commands=new LiveGliding(inv,vitals,()->null,1);
                    level.enter(1,player.snapshot());level.settleBetweenTicks();
                    var movedViews=new ArrayList<AuthoritativeMovement.Snapshot>();var output=new LiveBlockPublications();
                    var seeds=output.soundSeeds(DIM);var receipts=new ArrayList<StockPlayerTravel.Step>();
                    var levelRandom=new StockLevelRandom(900+scene*2L+col);simulation.bindRandomTicks(()->0,levelRandom);
                    var particles=new ArrayList<String>();var near=col==0;
                    output.bindVibrationParticles((dimension,pos,packet)->{
                        try{
                            var update=PlayParticlePackets.decode(packet);
                            check(dimension.equals(DIM)&&pos.equals(new Vec3(update.x(),update.y(),update.z()))&&
                                    !update.overrideLimiter()&&!update.alwaysShow()&&update.count()==1&&update.randomization()==PlayParticlePackets.Randomization.DEFAULT,
                                    "actual existing centered surface particle packet");
                            var current=player.snapshot().position();
                            check(StockParticleCommand.inRange(pos.x(),pos.y(),pos.z(),current.x(),current.y(),current.z(),32*32),"actual temporary player is centered in range");
                            if(!movedViews.isEmpty())check(current.equals(movedViews.getFirst().position()),"particle before native snap");
                            if((particles.size()&1)==0)check(update.particle().type()==PlayParticlePackets.Type.SPLASH&&update.yDist()==0&&update.xMaxSpeed()==1F,"actual splash particle");
                            else check(update.particle().type()==PlayParticlePackets.Type.BUBBLE&&update.yDist()==.01F&&update.xMaxSpeed()==.2F,"actual bubble particle");
                            particles.add(hex(packet));return near;
                        }catch(Exception e){throw new AssertionError(e);}
                    });
                    var surface=new StockPlayerBubbleColumn.Surface(simulation,levelRandom,output,DIM);
                    var source=new StockPlayerTravel.Source(player,level,items,BlockRaycast.Border.widest(),p->{
                        check(level.ownsLocalRelativeStart(1,p),"real current view");
                        random.snapshot(); // body cursor already returned
                        movedViews.add(p);
                    },step->{
                        check(player.snapshot().position().equals(step.at()),"sound at actual source cut");
                        if(step.sound().contains("splash"))check(movedViews.isEmpty(),"base splash before temporary view");
                        else check(step.sound().equals("minecraft:entity.player.swim")&&!movedViews.isEmpty(),"swim after body_back/view");
                        receipts.add(step);output.stockPlayerTravelSound(DIM,step.at(),step.entity(),step.sound(),step.volume(),step.pitch(),seeds.getAsLong());
                    },random,cells,-1,surface);
                    var drySeed=random.snapshot();var dry=vitals.environmentTick(1,player.snapshot(),level,inv,b->{throw new AssertionError();},source);
                    check(dry.isEmpty()&&random.snapshot().equals(drySeed)&&player.snapshot().position().equals(at)&&
                            player.knownDryServerEmission(),"actual completed prior dry body");
                    level.settleBetweenTicks();level.ageTickets(true);level.ageTickets(true);
                    pool(world,col,scene,1);
                    var physical=new HashMap<ChunkPos,byte[]>();for(var c:cols)physical.put(c,store.raw(c));
                    int priorFlags=0,priorPose=0;
                    for(int turn=1;turn<=8;turn++){
                        if(turn==3||turn==7){
                            pool(world,col,scene,turn==3?2:1);
                            for(var c:cols)physical.put(c,store.raw(c));
                        }
                        boolean attr=scene==5&&(turn==2||turn==7);
                        boolean sprint=scene==5&&turn>=2&&turn<7;
                        if(attr)commands.command(new PacketWriter().varInt(LiveGliding.COMMAND).varInt(1).varInt(sprint?1:2).varInt(0).toByteArray(),
                                binding,level,packet->{throw new AssertionError("settled stock sprint owner");});
                        movedViews.clear();receipts.clear();particles.clear();level.clearResidentReadSlots();
                        var before=player.snapshot();int oldAir=vitals.status().air();var beforeLevelSeed=levelRandom.snapshot();
                        var sample=FluidCurrents.at(cells,before.box(),false,new FluidCurrents.Eyes((int)Math.floor(at.x()),
                                at.y()+before.profile().body().pose().eyeHeight(1F),(int)Math.floor(at.z())));
                        var mean=sample.waterCurrent().impulse(.014,true);
                        if(!mean.equals(new Vec3(0,0,0))&&!mean.equals(sample.waterCurrent().impulse(.014,false)))meanCases++;
                        var packets=vitals.environmentTick(1,before,level,inv,b->{throw new AssertionError("no tracked damage");},source);
                        var after=player.snapshot();var v=after.physics().velocity();
                        check(player.knownDryServerEmission()&&after.position().equals(at)&&!after.physics().onGround()&&
                                fire(vitals)==-20&&vitals.fallDistance()==(buries(scene,turn)?0:3.25)&&vitals.health()==20,"actual water/bubble body returned "+scene+" "+col+" "+turn);
                        check(after.firstGood().equals(before.firstGood())&&after.lastGood().equals(before.lastGood())&&after.movePackets()==before.movePackets()
                                &&after.knownMovement().equals(before.knownMovement())&&!after.awaitingTeleport(),"no client authority change");
                        var actualPose=after.profile().body().pose();int flags=(sprint?8:0)|(actualPose==PlayerPose.SWIMMING?16:0);
                        if(actualPose==PlayerPose.SWIMMING)swimPose++;
                        if(active(turn)){
                            bubbleTurns++;check(!particles.isEmpty()&&particles.size()%4==0,"surface effect actual four-particle groups");
                            var probe=calcite.world.WorldgenRandom.Legacy.fromState(beforeLevelSeed);
                            for(int i=0;i<particles.size()*2;i++)probe.nextDouble();
                            check(levelRandom.snapshot().equals(probe.snapshot()),"actual eight level doubles per surface contact");
                            surfacePackets+=particles.size();if(!near)quietAudienceDraws+=particles.size()*2;
                        }else check(particles.isEmpty()&&levelRandom.snapshot().equals(beforeLevelSeed),"no surface level draws outside actual contact");
                        boolean airChanged=vitals.status().air()!=oldAir,flagsChanged=flags!=priorFlags,poseChanged=actualPose.wireId()!=priorPose;
                        if(airChanged)underwater++;if(vitals.status().air()>oldAir&&active(turn))breathing++;
                        boolean metadata=airChanged||flagsChanged||poseChanged;
                        check(packets.size()==(metadata?1:0)+(attr?1:0),"exact bubble/water presentation count");
                        if(metadata){
                            var fields=new ArrayList<PlayEntityMetadata.Field>();
                            if(flagsChanged)fields.add(new PlayEntityMetadata.Field(0,new PlayEntityMetadata.Tiny((byte)flags)));
                            if(airChanged)fields.add(new PlayEntityMetadata.Field(1,new PlayEntityMetadata.IntegerField(1,vitals.status().air())));
                            if(poseChanged)fields.add(new PlayEntityMetadata.Field(6,new PlayEntityMetadata.IntegerField(20,actualPose.wireId())));
                            check(Arrays.equals(packets.getFirst(),PlayEntityMetadata.write(new PlayEntityMetadata.Update(1,fields))),"actual dirty air/pose flags");
                        }
                        priorFlags=flags;priorPose=actualPose.wireId();
                        var temp=at;
                        if(!movedViews.isEmpty()){
                            check(movedViews.size()==2&&movedViews.getLast().equals(after),"one body and snap");
                            temp=movedViews.getFirst().position();views+=2;
                        }
                        var sounds=output.drain();check(sounds.size()==receipts.size()&&sounds.size()<=2,"actual sound owner receipts");
                        String splash="-",swim="-";
                        for(int i=0;i<sounds.size();i++){
                            String sound=soundRow(sounds.get(i),receipts.get(i));
                            if(receipts.get(i).sound().contains("splash")){splash=sound;splashes++;}
                            else{swim=sound;swims++;}
                        }
                        String row=scene+"\t"+col+"\t"+turn+"\t"+bits(temp.x())+"\t"+bits(temp.y())+"\t"+bits(temp.z())+"\t"+
                                bits(v.x())+"\t"+bits(v.y())+"\t"+bits(v.z())+"\t"+vitals.status().air()+"\t"+random.snapshot().seed()+
                                "\t"+bits(vitals.fallDistance())+"\t"+flags+"\t"+actualPose.wireId()+
                                "\t"+splash+"\t"+swim+"\t"+pattern(level)+"\t"+pending(level)+
                                "\t"+levelRandom.snapshot().seed()+"\t"+String.join(";",particles);
                        if(emit)System.out.println(row);else check(row.equals(nativeRows.get(rows)),"native water row "+rows+"\n"+row+"\n"+nativeRows.get(rows));
                        var fields=new LinkedHashMap<>(PlayerSaveFiles.withPose(vitals.snapshot(),DIM,new SavedPlayerPosition.Position(at.x(),at.y(),at.z()),
                                new SavedPlayerPosition.Rotation(0,0)).children());fields.put("Motion",vec(v.x(),v.y(),v.z()));fields.put("OnGround",new ByteTag((byte)0));
                        var uid=new UUID(3056,rows);files.save(uid,new CompoundTag(fields));
                        var cold=PlayerSaveFiles.readOnly(root.resolve("players/data")).load(uid).orElseThrow().data();
                        var coldBody=SavedPlayerPosition.stockJoinMotion(new MovementCollisionWorld(new LiveMovementGeometry(level::block,shapes,
                                BlockRaycast.Border.widest(),-64,320)),at,new AuthoritativeMovement.Angles(0,0),cold);
                        var coldVitals=new StockPlayVitals(cold);check(coldBody.snapshot().physics().velocity().equals(v)&&coldVitals.status().air()==vitals.status().air()
                                &&coldVitals.fallDistance()==(buries(scene,turn)?0:3.25)&&fire(coldVitals)==-20,"actual cold source state");
                        var asks=level.pendingResidentReadRows();level.settleBetweenTicks();
                        for(var r:asks){check(level.hasReadTicket(ChunkPos.unpack(r.key()),r.level()),"actual native UNKNOWN");issued++;}
                        level.ageTickets(true);level.ageTickets(true);for(var r:asks)check(!level.hasReadTicket(ChunkPos.unpack(r.key()),r.level()),"UNKNOWN expires");
                        player.beginServerTick();rows++;
                    }
                    level.leave(1);level.settleBetweenTicks();
                    for(var c:cols)check(Arrays.equals(physical.get(c),store.raw(c)),"held water terrain unchanged during source travel");
                    pool(world,col,scene,0);
                }
                for(int guard=0;guard<4;guard++){
                    var at=new Vec3(7.95,75.25,8.5);var nbt=StockPlayerGroundTravelTest.saved(new Vec3(.06,.125,0),false);
                    var player=body(level,at,nbt);var vitals=new StockPlayVitals(nbt);var inv=emptyInventory();
                    var random=new StockPlayerRandom(StockPlayerRandom.construct(guard).state());
                    var levelRandom=new StockLevelRandom(99+guard);simulation.bindRandomTicks(()->0,levelRandom);
                    var output=new LiveBlockPublications();
                    if(guard!=0)output.bindVibrationParticles((d,p,b)->{throw new AssertionError("unrepresented surface particle");});
                    var bound=guard==1?new StockLevelRandom(999):levelRandom;
                    var surface=new StockPlayerBubbleColumn.Surface(simulation,bound,output,DIM);
                    level.enter(1,player.snapshot());level.settleBetweenTicks();
                    var source=new StockPlayerTravel.Source(player,level,items,BlockRaycast.Border.widest(),p->{},step->{},random,cells,-1,surface);
                    vitals.environmentTick(1,player.snapshot(),level,inv,b->{},source);
                    check(player.knownDryServerEmission(),"actual dry predecessor");
                    if(guard!=3){
                        pool(world,0,0,1);vitals.environmentTick(1,player.snapshot(),level,inv,b->{},source);
                        check(player.knownDryServerEmission(),"actual wet predecessor");
                    }
                    if(guard==2)output.levelEvent(DIM,new BlockPos(8,75,8),2000,0);
                    pool(world,0,0,2);level.settleBetweenTicks();level.clearResidentReadSlots();
                    var prior=player.snapshot();var seed=random.snapshot();var lr=levelRandom.snapshot();
                    vitals.environmentTick(1,prior,level,inv,b->{},source);
                    check(player.snapshot().equals(prior)&&random.snapshot().equals(seed)&&levelRandom.snapshot().equals(lr)&&!player.knownDryServerEmission(),
                            "unproved surface owner/splash/ordering "+guard);
                    controls++;level.leave(1);level.settleBetweenTicks();pool(world,0,0,0);
                }
                check(store.original.loads==loads,"no extra terrain loads");
            }
        }finally{StockInsideReadOrderTest.cleanup(root);}
        check(rows==96&&splashes==12&&underwater>0&&controls==4&&breathing>0&&swimPose>0&&surfacePackets>0&&quietAudienceDraws>0,
                "actual surface counts "+splashes+"/"+swims+"/"+underwater+"/"+breathing+"/"+swimPose+"/"+surfacePackets);
        if(!emit)check(nativeRows.size()==rows,"all native rows");
        System.err.println(rows+" actual rows, "+bubbleTurns+" active surface, "+surfacePackets+" immediate particles, "+(surfacePackets*2)+" level double draws, "+
                quietAudienceDraws+" draws with empty audience, "+breathing+" air recovery, "+swimPose+" swim poses, "+splashes+" splashes, "+swims+" swim sounds, "+
                underwater+" air changes, "+views+" views, "+issued+" UNKNOWN, "+meanCases+" mean-current, "+controls+" refusals");
    }
}
