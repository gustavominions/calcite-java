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

public final class StockPlayerSprintSwimTest {
    static final String DIM="minecraft:overworld";
    static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    static final double[][] INITIAL={{7.85,75.25,.9,.125,.8,75,0},{8.05,75.25,-.85,0,-.8,75,3},
            {7.95,75.25,.6,-.125,.6,78,3},{8.05,75.25,-.8,.0029,.45,78,0},
            {7.05,75.25,0,.003,0,76,3},{8.95,75.25,.003,-.08,.002,78,3}};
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
    static void pool(LivePlayWorld world,int col,int top,int flow,boolean fill)throws Exception{
        for(int z=5;z<=11;z++)for(int y=74;y<=top;y++)for(int x=5;x<=11;x++){
            var p=new BlockPos(x-col*16,y,z);int state=fill?water(x>=8?flow:0):0;
            if(world.state(p).orElseThrow()!=state)check(world.replace(p,state,3).isPresent(),"actual held water transition "+p);
        }
        world.flush();
        check(world.stablePassiveSupport(),"completed held fluid edit");
    }
    public static void main(String[] args)throws Exception{
        boolean emit=args.length>0;List<String> nativeRows=List.of();
        if(!emit)try(var in=Objects.requireNonNull(StockPlayerSprintSwimTest.class.getResourceAsStream("stock-player-sprint-swim-source.tsv"))){
            nativeRows=new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().toList();
        }
        var root=Files.createTempDirectory("stock-player-sprint-swim");var assets=Path.of(System.getenv("CALCITE_TEST_PLAY_ASSETS"));
        int rows=0,splashes=0,swims=0,views=0,issued=0,underwater=0,controls=0,meanCases=0,sprinted=0,swimming=0;
        try{
            var store=new Store(root.resolve("terrain"),gen(assets));
            var shapes=MovementShapeCatalog.builtin();
            try(var level=new TicketedStockLevel(4,1,store,store.original.gen,new StockInsideReadOrderTest.Immediate(),true,
                    StockInsideReadOrderTest.TICKS,()->0L,StockInsideReadOrderTest.BOUNDS);var hold=level.holdSpawn(new ChunkPos(0,0))){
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
                    var q=INITIAL[scene];var at=new Vec3(q[0]-16*col,q[1],8.5);int top=(int)q[5],flow=(int)q[6];
                    var nbt=StockPlayerGroundTravelTest.saved(new Vec3(q[2],q[3],q[4]),false);
                    var player=body(level,at,nbt);var vitals=new StockPlayVitals(nbt);var inv=emptyInventory();
                    var random=new StockPlayerRandom(StockPlayerRandom.construct(scene*2L+col).state());
                    var binding=new PlayMotionBinding(player,()->AuthoritativeMovement.Rules.DEFAULT,()->true);
                    var commands=new LiveGliding(inv,vitals,()->null,1);
                    float pitch=new float[]{-30,30,-45,12,5,-90}[scene];
                    var rotation=binding.receive(new PlayMovementPackets.Rotation(0,pitch,0));
                    check(rotation.result().outcome()==AuthoritativeMovement.Outcome.ACCEPTED&&player.snapshot().facing().pitch()==pitch,
                            "actual existing ordinary rotation owner");
                    level.enter(1,player.snapshot());level.settleBetweenTicks();
                    var movedViews=new ArrayList<AuthoritativeMovement.Snapshot>();var output=new LiveBlockPublications();
                    var seeds=output.soundSeeds(DIM);var receipts=new ArrayList<StockPlayerTravel.Step>();
                    var source=new StockPlayerTravel.Source(player,level,items,BlockRaycast.Border.widest(),p->{
                        check(level.ownsLocalRelativeStart(1,p),"real current view");
                        random.snapshot(); // body cursor already returned
                        movedViews.add(p);
                    },step->{
                        check(player.snapshot().position().equals(step.at()),"sound at actual source cut");
                        if(step.sound().contains("splash"))check(movedViews.isEmpty(),"base splash before temporary view");
                        else check(step.sound().equals("minecraft:entity.player.swim")&&!movedViews.isEmpty(),"swim after body_back/view");
                        receipts.add(step);output.stockPlayerTravelSound(DIM,step.at(),step.entity(),step.sound(),step.volume(),step.pitch(),seeds.getAsLong());
                    },random,cells);
                    var drySeed=random.snapshot();var dry=vitals.environmentTick(1,player.snapshot(),level,inv,b->{throw new AssertionError();},source);
                    check(dry.isEmpty()&&random.snapshot().equals(drySeed)&&player.snapshot().position().equals(at)&&
                            player.knownDryServerEmission(),"actual completed prior dry body");
                    level.settleBetweenTicks();level.ageTickets(true);level.ageTickets(true);
                    pool(world,col,top,flow,true);
                    var physical=new HashMap<ChunkPos,byte[]>();for(var c:cols)physical.put(c,store.raw(c));
                    int priorFlags=0,priorPose=0;
                    for(int turn=1;turn<=8;turn++){
                        if(scene==2&&turn==4){
                            pool(world,col,top,flow,false);pool(world,col,75,flow,true);
                            for(var c:cols)physical.put(c,store.raw(c));
                        }
                        boolean attr=turn==2||turn==3||turn==5||turn==7||turn==8;
                        boolean sprint=turn==2||turn==3||turn==4||turn==7;
                        if(attr)commands.command(new PacketWriter().varInt(LiveGliding.COMMAND).varInt(1).varInt(sprint?1:2).varInt(0).toByteArray(),
                                binding,level,packet->{throw new AssertionError("settled owner sends dirty presentation");});
                        movedViews.clear();receipts.clear();level.clearResidentReadSlots();var before=player.snapshot();int oldAir=vitals.status().air();
                        var sample=FluidCurrents.at(cells,before.box(),false,new FluidCurrents.Eyes((int)Math.floor(at.x()),
                                at.y()+before.profile().body().pose().eyeHeight(1F),(int)Math.floor(at.z())));
                        var mean=sample.waterCurrent().impulse(.014,true);
                        if(!mean.equals(new Vec3(0,0,0))&&!mean.equals(sample.waterCurrent().impulse(.014,false)))meanCases++;
                        var packets=vitals.environmentTick(1,before,level,inv,b->{throw new AssertionError("no tracked damage");},source);
                        var after=player.snapshot();var v=after.physics().velocity();
                        check(player.knownDryServerEmission()&&after.position().equals(at)&&!after.physics().onGround()&&
                                fire(vitals)==-20&&vitals.fallDistance()==3.25&&vitals.health()==20,"actual water body returned "+scene+" "+col+" "+turn);
                        check(after.firstGood().equals(before.firstGood())&&after.lastGood().equals(before.lastGood())&&after.movePackets()==before.movePackets()
                                &&after.knownMovement().equals(before.knownMovement())&&!after.awaitingTeleport(),"no client authority change");
                        var pose=after.profile().body().pose();
                        int flags=(sprint?8:0)|(pose==PlayerPose.SWIMMING?16:0);
                        if(sprint)sprinted++;if(pose==PlayerPose.SWIMMING)swimming++;
                        boolean airChanged=vitals.status().air()!=oldAir,changedFlags=flags!=priorFlags,changedPose=pose.wireId()!=priorPose;
                        if(airChanged)underwater++;
                        boolean metadata=airChanged||changedFlags||changedPose;
                        check(packets.size()==(metadata?1:0)+(attr?1:0),"exact dirty presentation ordering "+scene+"/"+turn);
                        if(metadata){
                            var fields=new ArrayList<PlayEntityMetadata.Field>();
                            if(changedFlags)fields.add(new PlayEntityMetadata.Field(0,new PlayEntityMetadata.Tiny((byte)flags)));
                            if(airChanged)fields.add(new PlayEntityMetadata.Field(1,new PlayEntityMetadata.IntegerField(1,vitals.status().air())));
                            if(changedPose)fields.add(new PlayEntityMetadata.Field(6,new PlayEntityMetadata.IntegerField(20,pose.wireId())));
                            check(Arrays.equals(packets.getFirst(),PlayEntityMetadata.write(new PlayEntityMetadata.Update(1,fields))),"native flags/air/pose presentation");
                        }
                        if(attr){
                            var modifiers=sprint?List.of(new PlayAttributePackets.Modifier("minecraft:sprinting",(double).3F,PlayAttributePackets.Operation.ADD_MULTIPLIED_TOTAL)):
                                    List.<PlayAttributePackets.Modifier>of();
                            var attrs=new PlayAttributePackets.Attribute(26,(double).1F,modifiers);
                            check(Arrays.equals(packets.getLast(),PlayAttributePackets.write(new PlayAttributePackets.Update(1,List.of(attrs)))),"real sprint attribute packet");
                        }
                        double speed=vitals.movementSpeed(inv.equipment());
                        priorFlags=flags;priorPose=pose.wireId();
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
                                "\t"+flags+"\t"+pose.wireId()+"\t"+(turn==1?"-":bits(speed))+"\t"+splash+"\t"+swim+"\t"+pattern(level)+"\t"+pending(level);
                        if(emit)System.out.println(row);else check(row.equals(nativeRows.get(rows)),"native water row "+rows+"\n"+row+"\n"+nativeRows.get(rows));
                        var fields=new LinkedHashMap<>(PlayerSaveFiles.withPose(vitals.snapshot(),DIM,new SavedPlayerPosition.Position(at.x(),at.y(),at.z()),
                                new SavedPlayerPosition.Rotation(0,0)).children());fields.put("Motion",vec(v.x(),v.y(),v.z()));fields.put("OnGround",new ByteTag((byte)0));
                        var uid=new UUID(3056,rows);files.save(uid,new CompoundTag(fields));
                        var cold=PlayerSaveFiles.readOnly(root.resolve("players/data")).load(uid).orElseThrow().data();
                        var coldBody=SavedPlayerPosition.stockJoinMotion(new MovementCollisionWorld(new LiveMovementGeometry(level::block,shapes,
                                BlockRaycast.Border.widest(),-64,320)),at,new AuthoritativeMovement.Angles(0,0),cold);
                        var coldVitals=new StockPlayVitals(cold);check(coldBody.snapshot().physics().velocity().equals(v)&&coldVitals.status().air()==vitals.status().air()
                                &&coldVitals.fallDistance()==3.25&&fire(coldVitals)==-20
                                &&coldBody.snapshot().profile().body().pose()==PlayerPose.STANDING&&!coldBody.stockSprintSeen()
                                &&!coldBody.stockSwimPose(),"actual cold source state; transient sprint/pose not invented from save");
                        var asks=level.pendingResidentReadRows();level.settleBetweenTicks();
                        for(var r:asks){check(level.hasReadTicket(ChunkPos.unpack(r.key()),r.level()),"actual native UNKNOWN");issued++;}
                        level.ageTickets(true);level.ageTickets(true);for(var r:asks)check(!level.hasReadTicket(ChunkPos.unpack(r.key()),r.level()),"UNKNOWN expires");
                        player.beginServerTick();rows++;
                    }
                    level.leave(1);level.settleBetweenTicks();
                    for(var c:cols)check(Arrays.equals(physical.get(c),store.raw(c)),"held water terrain unchanged during source travel");
                    pool(world,col,top,flow,false);
                }
                for(int guard=0;guard<4;guard++){
                    var at=new Vec3(7.95,75.25,8.5);var nbt=StockPlayerGroundTravelTest.saved(new Vec3(.6,.125,0),false);
                    var player=body(level,at,nbt);var vitals=new StockPlayVitals(nbt);var inv=emptyInventory();
                    var random=new StockPlayerRandom(StockPlayerRandom.construct(guard).state());
                    level.enter(1,player.snapshot());level.settleBetweenTicks();
                    var source=new StockPlayerTravel.Source(player,level,items,BlockRaycast.Border.widest(),p->{},step->{throw new AssertionError("unproved water sound");},random,cells);
                    if(guard!=0){
                        vitals.environmentTick(1,player.snapshot(),level,inv,b->{},source);
                        check(player.knownDryServerEmission(),"proved dry predecessor");
                        if(guard==1){
                            var binding=new PlayMotionBinding(player,()->AuthoritativeMovement.Rules.DEFAULT,()->true,true);
                            // The prior-dry sprint transition is now owned;
                            // retain the genuine accepted shift refusal.
                            binding.receiveOnFootInput(PlayHeldInputPackets.write(new PlayHeldInputPackets.Input(PlayerHeldInput.SHIFT)));
                            new LiveGliding(inv,vitals,()->null,1).command(new PacketWriter().varInt(LiveGliding.COMMAND).varInt(1).varInt(1).varInt(0).toByteArray(),
                                    binding,level,packet->{throw new AssertionError("shift/sprint still unsupported in this source");});
                        }
                        else if(guard==2)random.unproved();
                        else vitals.bindEnteredWater(()->true,()->{}); // existing observer, not this body's authority
                    }
                    pool(world,0,78,3,true);level.settleBetweenTicks();level.clearResidentReadSlots();
                    var prior=player.snapshot();var seed=random.snapshot();
                    vitals.environmentTick(1,prior,level,inv,b->{},source);
                    check(player.snapshot().equals(prior)&&random.snapshot().equals(seed),"unproved history refused "+guard);
                    controls++;level.leave(1);level.settleBetweenTicks();pool(world,0,78,3,false);
                }
                // Deliberately leave the proved source after an actual
                // owned positive swim. Unknown prior RNG must not retain
                // the new short pose as a movement permission.
                {
                    var at=new Vec3(7.95,75.25,8.5);var nbt=StockPlayerGroundTravelTest.saved(new Vec3(.6,.125,0),false);
                    var player=body(level,at,nbt);var vitals=new StockPlayVitals(nbt);var inv=emptyInventory();
                    var random=new StockPlayerRandom(StockPlayerRandom.construct(77).state());
                    var wire=new PlayMotionBinding(player,()->AuthoritativeMovement.Rules.DEFAULT,()->true);
                    var commands=new LiveGliding(inv,vitals,()->null,1);
                    var sounds=new ArrayList<StockPlayerTravel.Step>();
                    level.enter(1,player.snapshot());level.settleBetweenTicks();
                    var source=new StockPlayerTravel.Source(player,level,items,BlockRaycast.Border.widest(),ignored->{},sounds::add,random,cells);
                    vitals.environmentTick(1,player.snapshot(),level,inv,ignored->{},source);
                    level.settleBetweenTicks();pool(world,0,78,0,true);
                    vitals.environmentTick(1,player.snapshot(),level,inv,ignored->{},source);
                    level.settleBetweenTicks();
                    commands.command(new PacketWriter().varInt(LiveGliding.COMMAND).varInt(1).varInt(1).varInt(0).toByteArray(),
                            wire,level,ignored->{throw new AssertionError("not settled");});
                    vitals.environmentTick(1,player.snapshot(),level,inv,ignored->{},source);
                    level.settleBetweenTicks();
                    check(player.snapshot().profile().body().pose()==PlayerPose.SWIMMING,"actual positive swim before retirement");
                    var before=player.snapshot();var seed=random.snapshot();random.unproved();sounds.clear();
                    vitals.environmentTick(1,before,level,inv,ignored->{},source);
                    check(player.snapshot().position().equals(before.position())&&player.snapshot().physics().velocity().equals(before.physics().velocity())
                            &&player.snapshot().profile().body().pose()==PlayerPose.STANDING&&!player.stockSwimPose()
                            &&!player.knownDryServerEmission()&&sounds.isEmpty()&&random.snapshot().equals(seed),
                            "unproved source preserves original standing fallback; no pretend native body");
                    controls++;level.leave(1);level.settleBetweenTicks();pool(world,0,78,0,false);
                }
                check(store.original.loads==loads,"no extra terrain loads");
            }
        }finally{StockInsideReadOrderTest.cleanup(root);}
        check(rows==96&&splashes==12&&swims>0&&underwater>0&&controls==5&&meanCases>0&&sprinted==48&&swimming==30,"water witness counts "+splashes+"/"+swims+"/"+underwater+"/"+meanCases+"/"+controls);
        if(!emit){check(nativeRows.size()==rows,"all native rows");System.out.println(rows+" exact native water body/cold states, "+sprinted+" sprint turns, "+swimming+" actual swim poses, "+splashes+" actual SPLASH, "+swims+" SWIM, "+underwater+" air changes, "+views+" views, "+issued+" UNKNOWN receipts, "+meanCases+" positive differing mean-current rows, "+controls+" history/observer controls");}
    }
}
