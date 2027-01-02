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

public final class StockPlayerSprintTransitionTest {
    static final String DIM="minecraft:overworld";
    static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    static final double[][] INITIAL={{7.85,64,.9,-.125,.8,64,0},{8.05,75.25,-.85,.2,-.8,78,3},
            {7.95,75.25,.6,-.125,.6,75,3},{8.05,64,-.85,-.05,-.8,64,3},
            {7.95,75.25,.9,.125,.8,78,0},{8.95,75.25,.003,-.08,.002,78,3}};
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
    static void pool(LivePlayWorld world,int col,int base,int top,int flow,boolean fill)throws Exception{
        for(int z=5;z<=11;z++)for(int y=base;y<=top;y++)for(int x=5;x<=11;x++){
            var p=new BlockPos(x-col*16,y,z);int state=fill?water(x>=8?flow:0):0;
            if(world.state(p).orElseThrow()!=state)check(world.replace(p,state,3).isPresent(),"actual held water transition "+p);
        }
        world.flush();
        check(world.stablePassiveSupport(),"completed held fluid edit");
    }
    public static void main(String[] args)throws Exception{
        boolean emit=args.length>0;List<String> nativeRows=List.of();
        if(!emit)try(var in=Objects.requireNonNull(StockPlayerSprintTransitionTest.class.getResourceAsStream("stock-player-sprint-transition-source.tsv"))){
            nativeRows=new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().toList();
        }
        var root=Files.createTempDirectory("stock-player-sprint-transition");var assets=Path.of(System.getenv("CALCITE_TEST_PLAY_ASSETS"));
        int rows=0,splashes=0,swims=0,views=0,issued=0,underwater=0,wetSteps=0,drySteps=0,landings=0,lifts=0,exits=0,airRecovery=0,
                dryEntryParticles=0,wetExitSuppressed=0,shortExits=0,activeEntries=0,controls=0;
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
                    boolean ground=scene==0||scene==3;int base=ground?64:74;
                    var nbt=StockPlayerGroundTravelTest.saved(new Vec3(q[2],q[3],q[4]),ground);
                    float pitch=new float[]{0,-30,30,0,15,-45}[scene];
                    var geometry=new LiveMovementGeometry(level::block,shapes,BlockRaycast.Border.widest(),-64,320);
                    var player=SavedPlayerPosition.stockJoinMotion(new MovementCollisionWorld(geometry),at,new AuthoritativeMovement.Angles(0,pitch),nbt);
                    var vitals=new StockPlayVitals(nbt);var inv=emptyInventory();
                    var random=new StockPlayerRandom(StockPlayerRandom.construct(scene*2L+col).state());
                    var binding=new PlayMotionBinding(player,()->AuthoritativeMovement.Rules.DEFAULT,()->true);
                    var commands=new LiveGliding(inv,vitals,()->null,1);
                    binding.receive(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));
                    binding.beginOwnerTick();
                    level.enter(1,player.snapshot());level.settleBetweenTicks();
                    var movedViews=new ArrayList<AuthoritativeMovement.Snapshot>();var output=new LiveBlockPublications();
                    var seeds=output.soundSeeds(DIM);var receipts=new ArrayList<StockPlayerTravel.Step>();
                    var splashCursor=new StockPlayerRandom[]{null};
                    var source=new StockPlayerTravel.Source(player,level,items,BlockRaycast.Border.widest(),p->{
                        check(level.ownsLocalRelativeStart(1,p),"real current view");
                        random.snapshot(); // body cursor already returned
                        movedViews.add(p);
                    },step->{
                        check(player.snapshot().position().equals(step.at()),"sound at actual source cut");
                        if(step.sound().contains("splash")){
                            check(movedViews.isEmpty(),"base splash before temporary view");
                            check(splashCursor[0]!=null&&random.snapshot().equals(splashCursor[0].snapshot()),
                                    "actual prior-dry particle cursor consumed before base SPLASH");
                        }
                        else check(step.sound().equals("minecraft:entity.player.swim")||step.sound().equals("minecraft:block.stone.step"),"ordinary wet/dry sound");
                        receipts.add(step);output.stockPlayerTravelSound(DIM,step.at(),step.entity(),step.sound(),step.volume(),step.pitch(),seeds.getAsLong());
                    },random,cells);
                    var drySeed=random.snapshot();var dry=vitals.environmentTick(1,player.snapshot(),level,inv,b->{throw new AssertionError();},source);
                    check(dry.isEmpty()&&random.snapshot().equals(drySeed)&&player.snapshot().position().equals(at)&&
                            player.knownDryServerEmission(),"actual completed prior dry body");
                    level.settleBetweenTicks();level.ageTickets(true);level.ageTickets(true);
                    var physical=new HashMap<ChunkPos,byte[]>();for(var c:cols)physical.put(c,store.raw(c));
                    int priorFlags=0,priorPose=0;
                    boolean previousWet=false,active=false;
                    for(int turn=1;turn<=9;turn++){
                        boolean wet=turn>=2&&turn<=4||turn>=7&&turn<=8;
                        boolean exiting=!wet&&previousWet;
                        if(wet!=previousWet){
                            pool(world,col,base,top,flow,wet);
                            for(var c:cols)physical.put(c,store.raw(c));
                        }
                        boolean start=turn==(scene==2||scene==3?2:1)||
                                ((scene==3||scene==4)&&turn==6);
                        boolean stop=((scene==3||scene==4)&&turn==4)||
                                ((scene==0||scene==2||scene==3||scene==4)&&turn==9)||(scene==5&&turn==8);
                        boolean attr=start||stop;
                        if(start)active=true;if(stop)active=false;
                        if(attr)commands.command(new PacketWriter().varInt(LiveGliding.COMMAND).varInt(1).varInt(active?1:2).varInt(0).toByteArray(),
                                binding,level,packet->{throw new AssertionError("settled owner sends dirty presentation");});
                        boolean particle=active&&!previousWet&&ground;
                        if(wet&&!previousWet&&active){activeEntries++;if(particle)dryEntryParticles++;}
                        if(exiting&&active)wetExitSuppressed++;
                        movedViews.clear();receipts.clear();level.clearResidentReadSlots();var before=player.snapshot();int oldAir=vitals.status().air();
                        splashCursor[0]=null;
                        if(wet&&!previousWet){
                            var expected=new StockPlayerRandom(random.snapshot());
                            if(particle){expected.nextDouble();expected.nextDouble();}
                            expected.nextFloat();expected.nextFloat();
                            for(int i=0,n=(int)Math.ceil(1F+before.profile().body().pose().width(1F)*20F)*5;i<n;i++)expected.nextDouble();
                            splashCursor[0]=expected;
                        }
                        var packets=vitals.environmentTick(1,before,level,inv,b->{throw new AssertionError("no tracked damage");},source);
                        var after=player.snapshot();var v=after.physics().velocity();
                        check(player.knownDryServerEmission()&&after.position().equals(at)&&
                                fire(vitals)==-20&&vitals.fallDistance()==3.25&&vitals.health()==20,"actual water body returned "+scene+" "+col+" "+turn);
                        check(after.firstGood().equals(before.firstGood())&&after.lastGood().equals(before.lastGood())&&after.movePackets()==before.movePackets()
                                &&after.knownMovement().equals(before.knownMovement())&&!after.awaitingTeleport(),"no client authority change");
                        var pose=after.profile().body().pose();
                        int flags=(active?8:0)|(pose==PlayerPose.SWIMMING?16:0);
                        if(!before.physics().onGround()&&after.physics().onGround())landings++;
                        if(before.physics().onGround()&&!after.physics().onGround())lifts++;
                        if(exiting){
                            exits++;if(vitals.status().air()>oldAir)airRecovery++;
                            if(before.profile().body().pose()==PlayerPose.SWIMMING){
                                shortExits++;
                                check(after.profile().body().pose()==PlayerPose.STANDING&&!player.stockSwimPose(),"actual short wet body exits into ordinary standing");
                                if(!movedViews.isEmpty())check(movedViews.getFirst().profile().body().pose()==PlayerPose.SWIMMING,
                                        "actual old swim dimensions retained through temporary dry body");
                            }
                        }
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
                            var modifiers=active?List.of(new PlayAttributePackets.Modifier("minecraft:sprinting",(double).3F,PlayAttributePackets.Operation.ADD_MULTIPLIED_TOTAL)):
                                    List.<PlayAttributePackets.Modifier>of();
                            var attrs=new PlayAttributePackets.Attribute(26,(double).1F,modifiers);
                            check(Arrays.equals(packets.getLast(),PlayAttributePackets.write(new PlayAttributePackets.Update(1,List.of(attrs)))),"real sprint attribute packet");
                        }
                        priorFlags=flags;priorPose=pose.wireId();
                        var temp=at;
                        if(!movedViews.isEmpty()){
                            check(movedViews.size()==2&&movedViews.getLast().equals(after),"one body and snap");
                            temp=movedViews.getFirst().position();views+=2;
                        }
                        var sounds=output.drain();check(sounds.size()==receipts.size()&&sounds.size()<=3,"actual registered sound owner receipts");
                        String splash="-";var emitted=new ArrayList<String>();boolean stoneStep=false;
                        for(int i=0;i<sounds.size();i++){
                            String sound=soundRow(sounds.get(i),receipts.get(i));
                            if(receipts.get(i).sound().contains("splash")){splash=sound;splashes++;}
                            else{
                                emitted.add(sound);
                                if(receipts.get(i).sound().contains("stone.step"))stoneStep=true;else swims++;
                            }
                        }
                        String steps=emitted.isEmpty()?"-":(stoneStep?"minecraft:step":"minecraft:swim")+","+String.join(";",emitted);
                        if(stoneStep){if(!wet){drySteps++;check(emitted.size()==1,"dry step");}
                            else{wetSteps++;check(emitted.size()==2&&emitted.getFirst().startsWith("entity.player.swim"),"native wet STEP order");}}
                        var phys=after.physics();
                        String row=scene+"\t"+col+"\t"+turn+"\t"+bits(temp.x())+"\t"+bits(temp.y())+"\t"+bits(temp.z())+"\t"+
                                bits(v.x())+"\t"+bits(v.y())+"\t"+bits(v.z())+"\t"+vitals.status().air()+"\t"+random.snapshot().seed()+
                                "\t"+flags+"\t"+pose.wireId()+"\t"+particle+"\t"+
                                (player.stockSprintSeen()?bits(vitals.movementSpeed(inv.equipment())):"-")+"\t"+bits(vitals.fallDistance())+"\t"+phys.onGround()+"\t"+
                                phys.horizontalCollision()+"\t"+phys.verticalCollision()+"\t"+phys.verticalBelow()+"\t"+StockPlayerGroundTravelTest.bs(phys.supportingBlock())+
                                "\t"+splash+"\t"+steps+"\t"+pattern(level)+"\t"+pending(level);
                        if(emit)System.out.println(row);else check(row.equals(nativeRows.get(rows)),"native water row "+rows+"\n"+row+"\n"+nativeRows.get(rows));
                        var fields=new LinkedHashMap<>(PlayerSaveFiles.withPose(vitals.snapshot(),DIM,new SavedPlayerPosition.Position(at.x(),at.y(),at.z()),
                                new SavedPlayerPosition.Rotation(0,0)).children());fields.put("Motion",vec(v.x(),v.y(),v.z()));fields.put("OnGround",new ByteTag((byte)(phys.onGround()?1:0)));
                        var uid=new UUID(3056,rows);files.save(uid,new CompoundTag(fields));
                        var cold=PlayerSaveFiles.readOnly(root.resolve("players/data")).load(uid).orElseThrow().data();
                        var coldBody=SavedPlayerPosition.stockJoinMotion(new MovementCollisionWorld(new LiveMovementGeometry(level::block,shapes,
                                BlockRaycast.Border.widest(),-64,320)),at,new AuthoritativeMovement.Angles(0,0),cold);
                        var coldVitals=new StockPlayVitals(cold);check(coldBody.snapshot().physics().velocity().equals(v)&&coldVitals.status().air()==vitals.status().air()
                                &&coldBody.snapshot().physics().onGround()==phys.onGround()
                                &&coldVitals.fallDistance()==3.25&&fire(coldVitals)==-20
                                &&coldBody.snapshot().profile().body().pose()==PlayerPose.STANDING&&!coldBody.stockSprintSeen()
                                &&!coldBody.stockSwimPose(),"actual cold source state; transient sprint/pose not invented from save");
                        var asks=level.pendingResidentReadRows();level.settleBetweenTicks();
                        for(var r:asks){check(level.hasReadTicket(ChunkPos.unpack(r.key()),r.level()),"actual native UNKNOWN");issued++;}
                        level.ageTickets(true);level.ageTickets(true);for(var r:asks)check(!level.hasReadTicket(ChunkPos.unpack(r.key()),r.level()),"UNKNOWN expires");
                        player.beginServerTick();previousWet=wet;rows++;
                    }
                    level.leave(1);level.settleBetweenTicks();
                    for(var c:cols)check(Arrays.equals(physical.get(c),store.raw(c)),"held water terrain unchanged during source travel");
                    pool(world,col,base,top,flow,false);

                }
                // Positive dry sprint -> current wet cut with lost
                // private random proof, and positive short wet body ->
                // dry ceiling with no standing fit. No guessed source
                // may spend the particle or carry the short pose onward.
                for(int guard=0;guard<2;guard++){
                    var at=new Vec3(7.95,guard==0?64:75.25,8.5);int base=guard==0?64:74,top=guard==0?64:78;
                    var nbt=StockPlayerGroundTravelTest.saved(new Vec3(.6,-.125,0),guard==0);
                    var player=body(level,at,nbt);var vitals=new StockPlayVitals(nbt);var inv=emptyInventory();
                    var random=new StockPlayerRandom(StockPlayerRandom.construct(99+guard).state());
                    var binding=new PlayMotionBinding(player,()->AuthoritativeMovement.Rules.DEFAULT,()->true);
                    var commands=new LiveGliding(inv,vitals,()->null,1);var sounds=new ArrayList<StockPlayerTravel.Step>();
                    level.enter(1,player.snapshot());level.settleBetweenTicks();
                    var source=new StockPlayerTravel.Source(player,level,items,BlockRaycast.Border.widest(),ignored->{},sounds::add,random,cells);
                    vitals.environmentTick(1,player.snapshot(),level,inv,ignored->{},source);level.settleBetweenTicks();
                    commands.command(new PacketWriter().varInt(LiveGliding.COMMAND).varInt(1).varInt(1).varInt(0).toByteArray(),
                            binding,level,ignored->{throw new AssertionError("not settled");});
                    if(guard==1)pool(world,0,base,top,0,true);
                    vitals.environmentTick(1,player.snapshot(),level,inv,ignored->{},source);level.settleBetweenTicks();
                    check(player.knownDryServerEmission()&&random.precise()&&(guard==0||player.stockSwimPose()),"actual positive predecessor");
                    calcite.game.BlockPos ceiling=null;
                    if(guard==0){random.unproved();pool(world,0,base,top,0,true);}
                    else{
                        pool(world,0,base,top,0,false);
                        ceiling=new BlockPos(7,76,8);
                        int stone=REG.blockStates().decode(new StringTag("minecraft:stone"));
                        check(world.replace(ceiling,stone,3).isPresent(),"actual obstructed standing fit");world.flush();
                    }
                    level.settleBetweenTicks();var before=player.snapshot();var seed=random.snapshot();sounds.clear();
                    vitals.environmentTick(1,before,level,inv,ignored->{},source);
                    check(player.snapshot().position().equals(before.position())&&player.snapshot().physics().velocity().equals(before.physics().velocity())
                            &&!player.knownDryServerEmission()&&!player.stockSwimPose()&&random.snapshot().equals(seed)&&sounds.isEmpty(),
                            "no invented boundary transition "+guard);
                    if(ceiling!=null){check(world.replace(ceiling,0,3).isPresent(),"restore actual ceiling control");world.flush();}
                    controls++;level.leave(1);level.settleBetweenTicks();pool(world,0,base,top,0,false);
                }
                check(store.original.loads==loads,"no extra terrain loads");
            }
        }finally{StockInsideReadOrderTest.cleanup(root);}
        check(rows==108&&splashes==24&&swims>0&&wetSteps>0&&exits==24&&airRecovery>0&&dryEntryParticles>0&&wetExitSuppressed>0&&shortExits>0&&activeEntries>0&&controls==2,
                "transition witness counts "+splashes+"/"+swims+"/"+wetSteps+"/"+exits+"/"+airRecovery+"/"+dryEntryParticles+"/"+wetExitSuppressed+"/"+shortExits);
        if(!emit){check(nativeRows.size()==rows,"all native rows");System.out.println(rows+" exact native sprint-transition body/cold states, "+activeEntries+" active dry-to-wet, "+
                dryEntryParticles+" drawn entry particle cuts, "+wetExitSuppressed+" active wet exits without particles, "+shortExits+" actual short-to-standing exits, "+
                splashes+" SPLASH, "+swims+" swim sounds, "+wetSteps+" wet STEP, "+drySteps+" dry STEP, "+exits+" exits, "+airRecovery+" air recoveries, "+views+" views, "+issued+" UNKNOWN receipts, "+controls+" actual transition refusals");}
    }
}
