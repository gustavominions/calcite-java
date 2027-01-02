package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.*;

import static calcite.runtime.StockInsideReadOrderTest.check;
import static calcite.runtime.StockPlayerAirTravelTest.*;

public final class StockPlayerBubbleOrderTest {
    static final String DIM="minecraft:overworld";
    static final double[][] INITIAL={{7.85,.9,.125,.8},{8.05,0,.08,0},{7.85,.6,.1,.6},
            {7.85,.012,-.28,0},{7.95,.4,-.125,.003},{8.05,-.35,.125,.4}};
    static boolean direct(int scene){return scene==0||scene==1||scene==4;}
    static int start(int scene){return direct(scene)?1:3;}
    static boolean active(int scene,int turn){return turn>=start(scene)&&turn<=4;}
    static boolean submerged(int scene,int turn){return !direct(scene)&&scene!=5&&turn>=3;}
    static String hex(byte[] b){return HexFormat.of().formatHex(b);}
    static int id(byte[] b)throws Exception{return new PacketReader(b).varInt();}
    static void pool(LivePlayWorld world,int col,int scene,int stage)throws Exception{
        int top=stage==1?80:direct(scene)||scene==5?75:76;
        for(int z=5;z<=11;z++)for(int y=74;y<=80;y++)for(int x=5;x<=11;x++){
            boolean here=stage==2&&(x==7||x==8)&&(scene!=4||x==8)&&(y==top||!direct(scene)&&y==75);
            boolean drag=scene==1||scene==3||scene==5&&x==7;
            int state=stage==0||y>top?0:here?StockPlayerSurfaceBubbleTest.bubble(drag):
                    StockPlayerSurfaceBubbleTest.water(x>=9&&scene==2?3:0);
            var pos=new BlockPos(x-col*16,y,z);
            if(world.state(pos).orElseThrow()!=state)check(world.replace(pos,state,3).isPresent(),"actual combined surface transition");
        }
        world.flush();check(world.stablePassiveSupport(),"settled actual combined fluid");
    }
    static void dose(StockPlayVitals v,int scene)throws Exception{
        var k=scene==5?MobEffects.Kind.WATER_BREATHING:MobEffects.Kind.DOLPHINS_GRACE;
        if(scene==5){
            check(v.effects().chain().add(new MobEffects.Active(k,new MobEffects.Details(8,0,true,true,true),List.of()),null,v.effects()),"actual weaker aquatic effect");
            check(v.effects().chain().add(new MobEffects.Active(k,1,1),null,v.effects()),"actual hidden aquatic chain");
        }else check(v.effects().chain().add(new MobEffects.Active(k,1,0),null,v.effects()),"actual one tick aquatic effect");
        v.flushEffects();
    }
    public static void main(String[] args)throws Exception{
        boolean emit=args.length>0;List<String> nativeRows=List.of();
        if(!emit)try(var in=Objects.requireNonNull(StockPlayerBubbleOrderTest.class.getResourceAsStream("stock-player-bubble-order-source.tsv"))){
            nativeRows=new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().toList();
        }
        var inputs=new ArrayList<String>();var bodyRows=new ArrayList<String>();
        List<String> nativeInputs=List.of();
        if(!emit)try(var in=Objects.requireNonNull(StockPlayerBubbleOrderTest.class.getResourceAsStream("stock-player-bubble-order-inputs.tsv"))){
            nativeInputs=new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().toList();
        }
        var root=Files.createTempDirectory("stock-player-bubble-order");var assets=Path.of(System.getenv("CALCITE_TEST_PLAY_ASSETS"));
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        int soundId=id(new PlaySoundPackets.At(new PlaySoundPackets.Registered(1),PlaySoundPackets.Source.PLAYERS,
                PlaySoundPackets.Position.fromBlocks(0,0,0),1,1,0).encode());
        int metaId=id(PlayEntityMetadata.write(new PlayEntityMetadata.Update(1,List.of(new PlayEntityMetadata.Field(0,new PlayEntityMetadata.Tiny((byte)0))))));
        int addId=id(PlayMobEffectPackets.write(new PlayMobEffectPackets.Update(1,MobEffects.Kind.WATER_BREATHING.id(),0,600,6)));
        int removeId=id(PlayMobEffectPackets.write(new PlayMobEffectPackets.Remove(1,MobEffects.Kind.WATER_BREATHING.id())));
        int rows=0,surface=0,splash=0,swim=0,particles=0,stayed=0,notices=0,merged=0,views=0,issued=0,controls=0;
        try{
            var store=new StockPlayerSurfaceBubbleTest.Store(root.resolve("terrain"),gen(assets));
            var shapes=MovementShapeCatalog.builtin();
            try(var level=new TicketedStockLevel(4,1,store,store.original.gen,new StockInsideReadOrderTest.Immediate(),true,
                    StockInsideReadOrderTest.TICKS,()->0L,StockInsideReadOrderTest.BOUNDS);var hold=level.holdSpawn(new ChunkPos(0,0));
                var simulation=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),StockPlayerSurfaceBubbleTest.noSimulationWork())){
                var cols=new ArrayList<ChunkPos>();for(int x=-2;x<=1;x++)for(int z=-1;z<=1;z++)cols.add(new ChunkPos(x,z));
                level.restoreTickets(cols.stream().map(c->new TicketSavedData.Restored(c,new ChunkTickets.Ticket(ChunkTickets.Type.ENDER_PEARL,31))).toList());
                for(var c:cols)StockLocalBlockCommandOwnerTest.load(level,c);
                level.promoteWaitingBodies();level.settleBetweenTicks();level.bindStockPlayerRain(()->false,(p,r)->false);
                var world=new LivePlayWorld(level,true,e->{});
                var fluidWorld=new LiveFluidWorld(world,shapes,new LiveFluidWorld.Effects(){
                    public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
                    public void event(BlockPos p,int id,int v){throw new AssertionError();}
                    public void sound(BlockPos p,String key){throw new AssertionError();}
                    public void blockChanged(BlockPos p){throw new AssertionError();}
                },new Random(0),1,2,false,true,true);
                var cells=new LiveFluidCurrents(world,fluidWorld);
                var disk=new ItemEntityAnvil(root.resolve("entities"));for(var c:cols)disk.initializeIfAbsent(c,List.of(),0,()->{});
                var items=new LiveItemEntities(new LiveItemPhysics(level,shapes,-64,320),disk,
                        ()->{throw new AssertionError("no actor admission");},()->{throw new AssertionError("no actor UUID");});
                for(var c:cols)items.activate(c);
                var files=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());int loads=store.original.loads;
                for(int scene=0;scene<INITIAL.length;scene++)for(int col=0;col<2;col++){
                    var q=INITIAL[scene];var at=new Vec3(q[0]-16*col,75.25,8.5);
                    var nbt=StockPlayerGroundTravelTest.saved(new Vec3(q[1],q[2],q[3]),false);
                    var player=body(level,at,nbt);var vitals=new StockPlayVitals(nbt);var inv=emptyInventory();
                    vitals.bindStockRespiration(registry);
                    var random=new StockPlayerRandom(StockPlayerRandom.construct(scene*2L+col).state());
                    var levelRandom=new StockLevelRandom(1100+scene*2L+col);simulation.bindRandomTicks(()->0,levelRandom);
                    var binding=new PlayMotionBinding(player,()->AuthoritativeMovement.Rules.DEFAULT,()->true);
                    var commands=new LiveGliding(inv,vitals,()->null,1);
                    var output=new LiveBlockPublications();var actualSeeds=output.soundSeeds(DIM);int[] soundCounter={0};
                    java.util.function.LongSupplier seeds=()->{soundCounter[0]++;return actualSeeds.getAsLong();};
                    var moved=new ArrayList<AuthoritativeMovement.Snapshot>();var order=new ArrayList<String>();
                    var self=new ArrayList<byte[]>();var immediate=new ArrayList<LiveBlockPublications.Packet>();
                    var levelAtSound=new ArrayList<calcite.world.WorldgenRandom.Legacy.State>();var particlePackets=new ArrayList<byte[]>();
                    vitals.bindEffects(1,p->{self.add(p);order.add("E"+hex(p));},inv::equipment);
                    vitals.flushEffects();
                    output.bindFrameLoadSounds(sound->{
                        check(sound.except()==1&&sound.radius()==16&&
                                LiveBlockPublications.packetsFor(List.of(sound),1,(d,c,l)->true,(d,p,r)->true).isEmpty(),"actual immediate self-excluded sound");
                        check(player.snapshot().position().equals(moved.isEmpty()?at:moved.getFirst().position()),"sound at native current body flush");
                        immediate.add(sound);order.add("S"+hex(sound.body()));levelAtSound.add(levelRandom.snapshot());
                    });
                    output.bindVibrationParticles((d,p,body)->{
                        check(d.equals(DIM)&&player.snapshot().position().equals(moved.isEmpty()?at:moved.getFirst().position()),"native surface before snap");
                        particlePackets.add(body);order.add("P"+hex(body));return true;
                    });
                    var surfaceSource=new StockPlayerBubbleColumn.Surface(simulation,levelRandom,output,DIM,seeds);
                    var source=new StockPlayerTravel.Source(player,level,items,BlockRaycast.Border.widest(),
                            p->{check(level.ownsLocalRelativeStart(1,p),"actual held current player view");moved.add(p);},
                            step->output.stockPlayerTravelSound(DIM,step.at(),step.entity(),step.sound(),step.volume(),step.pitch(),seeds.getAsLong()),
                            random,cells,6,surfaceSource);
                    level.enter(1,player.snapshot());level.settleBetweenTicks();
                    vitals.tick(2,false,false,false,false);vitals.environmentTick(1,player.snapshot(),level,inv,b->{},source);
                    check(player.knownDryServerEmission(),"actual completed dry predecessor");output.drain();moved.clear();
                    pool(world,col,scene,direct(scene)?2:1);
                    var physical=new HashMap<ChunkPos,byte[]>();for(var c:cols)physical.put(c,store.raw(c));
                    int priorFlags=0,priorPose=0;
                    for(int turn=1;turn<=6;turn++){
                        if(!direct(scene)&&turn==3||turn==5){
                            pool(world,col,scene,turn==3?2:1);for(var c:cols)physical.put(c,store.raw(c));
                        }
                        boolean attr=scene==4&&(turn==1||turn==5)||scene==5&&(turn==2||turn==5);
                        boolean sprint=scene==4&&turn<=4||scene==5&&turn>=2&&turn<=4;
                        if(attr)commands.command(new PacketWriter().varInt(LiveGliding.COMMAND).varInt(1).varInt(sprint?1:2).varInt(0).toByteArray(),
                                binding,level,p->{throw new AssertionError("settled body flag owner");});
                        if(scene>=3&&turn==start(scene))dose(vitals,scene);
                        moved.clear();order.clear();self.clear();immediate.clear();levelAtSound.clear();particlePackets.clear();
                        level.clearResidentReadSlots();
                        var before=player.snapshot();var lr=levelRandom.snapshot();
                        var oldSeed=random.snapshot();int oldAir=vitals.status().air();int oldSounds=soundCounter[0];
                        var oldPose=before.profile().body().pose();double eye=at.y()+oldPose.eyeHeight(1F);
                        var sample=FluidCurrents.at(cells,before.box(),false,new FluidCurrents.Eyes((int)Math.floor(at.x()),eye,(int)Math.floor(at.z())));
                        boolean breathWater=sample.waterEyes()&&!StockPlayerBubbleColumn.bubble(cells,level.block(new BlockPos((int)Math.floor(at.x()),(int)Math.floor(eye),(int)Math.floor(at.z()))).orElseThrow());
                        boolean preBreathes=vitals.effects().stockBreathesNow();
                        boolean expectedSwim=sprint&&(player.stockSwimPose()||sample.swimmableEyes()&&cells.swimmable(cells.fluid(level.block(new BlockPos((int)Math.floor(at.x()),(int)Math.floor(at.y()),(int)Math.floor(at.z()))).orElseThrow()).id()));
                        var pushed=sample.waterCurrent().push(.014,true,before.physics().velocity());
                        var wanted=player.heldWaterServerVector(pushed,expectedSwim,false);
                        // Independent pre-commit input to the projection:
                        // borrow the actual detached free-water receipt,
                        // and its exact precise bubble contact plan. This
                        // consumes no live motion, cursor or resident read.
                        Vec3 projectedEnd=null;boolean projectedSwim=false;
                        StockPlayerBubbleColumn.Cut projectedContacts=null;
                        if(active(scene,turn)){
                            check(wanted!=null,"actual held body vector input");
                            var offered=player.prepareHeldWaterServerTravel(pushed,expectedSwim,false,0F,
                                    vitals.effects().stockGraceAfterCountdown(),null,p->{
                                        int state=level.block(p).orElse(-1);
                                        if(state==0)return AuthoritativeMovement.WaterStanding.AIR;
                                        return StockPlayerWaterTravel.water(state)||StockPlayerBubbleColumn.bubble(cells,state)?
                                                AuthoritativeMovement.WaterStanding.WATER:AuthoritativeMovement.WaterStanding.UNPROVED;
                                    });
                            check(offered!=null,"actual projection body receipt");
                            projectedEnd=offered.end();projectedSwim=offered.stepped();offered.close();
                            var column=ChunkPos.containing(at.x(),at.z());
                            var plan=new NativeResidentChunkReads.Plan(k->level.fullResidencyOrder(ChunkPos.unpack(k)));
                            projectedContacts=StockPlayerBubbleColumn.prepare(level,cells,level.editable(column).orElseThrow().world(),column,
                                    at,projectedEnd,wanted,oldPose,plan,surfaceSource);
                            check(projectedContacts!=null&&projectedContacts.hasSurface(),"actual pre-commit projection contacts");
                        }
                        boolean defer=vitals.canDeferStockBreathing(2,false,inv,before);
                        vitals.tick(2,false,false,defer,false).ifPresent(p->order.add("H"+hex(p)));
                        var packets=vitals.environmentTick(1,before,level,inv,p->{},source);
                        for(var p:packets)order.add("M"+hex(p));
                        var after=player.snapshot();var velocity=after.physics().velocity();var pose=after.profile().body().pose();
                        check(player.knownDryServerEmission()&&after.position().equals(at)&&!after.physics().onGround()&&
                                fire(vitals)==-20&&vitals.fallDistance()==(submerged(scene,turn)?0:3.25)&&vitals.health()==20,
                                "actual combined body "+scene+"/"+col+"/"+turn+" defer="+defer+" known="+player.knownDryServerEmission()+" fire="+fire(vitals)+" fall="+vitals.fallDistance()+" motion="+after.physics()+" order="+order);
                        check(after.firstGood().equals(before.firstGood())&&after.lastGood().equals(before.lastGood())
                                &&after.movePackets()==before.movePackets()&&after.knownMovement().equals(before.knownMovement()),"unchanged accepted client motion");
                        var queued=output.drain();var temp=moved.isEmpty()?at:moved.getFirst().position();
                        if(!moved.isEmpty()){check(moved.size()==2&&moved.getLast().equals(after),"actual temp and snap");views+=2;}
                        int flags=(sprint?8:0)|(pose==PlayerPose.SWIMMING?16:0);
                        if(active(scene,turn)){
                            surface++;check(queued.isEmpty()&&!particlePackets.isEmpty()&&particlePackets.size()%4==0,"actual immediate surface packet path");
                            var cursor=calcite.world.WorldgenRandom.Legacy.fromState(lr);
                            for(int i=0;i<particlePackets.size()*2;i++)cursor.nextDouble();
                            check(levelRandom.snapshot().equals(cursor.snapshot()),"actual shared level eight doubles per surface contact");
                            particles+=particlePackets.size();
                            int firstParticle=0;while(!order.get(firstParticle).startsWith("P"))firstParticle++;
                            boolean hasSplash=false,hasSwim=false;
                            for(int i=0;i<immediate.size();i++){
                                var heard=immediate.get(i);var sound=(PlaySoundPackets.At)PlaySoundPackets.decode(heard.body());
                                int sid=((PlaySoundPackets.Registered)sound.holder()).registryId();
                                if(sid==ScalarItemStacks.builtin().stockSoundId("minecraft:entity.player.swim")){swim++;hasSwim=true;}else{splash++;hasSplash=true;}
                                check(order.indexOf("S"+hex(heard.body()))<firstParticle,"all actual heard before surface particles");
                            }
                            for(var p:self){
                                int kind=id(p);
                                if(kind==addId||kind==removeId){
                                    notices++;check(order.indexOf("E"+hex(p))<firstParticle,"native base effect notice before surface");
                                    for(var sound:immediate)check(order.indexOf("E"+hex(p))<order.indexOf("S"+hex(sound.body())),"base own_sound held behind effect notice");
                                }else check(kind!=metaId,"no standalone effect metadata on surface turn");
                            }
                            for(var p:packets)if(id(p)==metaId){
                                var fields=PlayEntityMetadata.read(p).fields();
                                boolean effect=fields.stream().anyMatch(f->f.slot()==PlayEntityMetadata.EFFECT_PARTICLES_SLOT||f.slot()==PlayEntityMetadata.EFFECT_AMBIENCE_SLOT);
                                if(effect){
                                    if(fields.stream().anyMatch(f->f.slot()==0||f.slot()==1||f.slot()==6))merged++;
                                    check(order.indexOf("M"+hex(p))>firstParticle,"settled effect and body dirty packet after native surface");
                                }
                            }
                            if(moved.isEmpty()&&!immediate.isEmpty()){
                                stayed++;var first=calcite.world.WorldgenRandom.Legacy.fromState(lr);
                                for(int i=0;i<8;i++)first.nextDouble();
                                check(levelAtSound.getFirst().equals(first.snapshot()),"native stayed splash flushed only after first surface's eight draws");
                            }else for(var cursorAtSound:levelAtSound)check(cursorAtSound.equals(lr),"native moving body's heard flush before surface draws");
                            // Native projection inputs are the independent
                            // pre-commit receipt above, not packet outputs.
                            check(temp.equals(projectedEnd)&&hasSplash==(turn==1)&&hasSwim==projectedSwim,
                                    "actual delivered source matches independent presentation cut");
                            var contactText=new ArrayList<String>();for(var c:projectedContacts.contacts())if(c.above())contactText.add(c.at().x()+","+c.at().y()+","+c.at().z());
                            int effectCode=scene==3&&turn==3||scene==4&&turn==1?1:scene==5&&turn==3?2:0;
                            var v=before.physics().velocity();
                            String input=scene+"\t"+col+"\t"+turn+"\t"+oldSeed.seed()+"\t"+lr.seed()+"\t"+oldSounds+
                                    "\t"+bits(at.x())+"\t"+bits(at.y())+"\t"+bits(at.z())+"\t"+bits(v.x())+"\t"+bits(v.y())+"\t"+bits(v.z())+
                                    "\t"+Float.floatToRawIntBits(oldPose.width(1F))+"\t"+bits(temp.x())+"\t"+bits(temp.y())+"\t"+bits(temp.z())+
                                    "\t"+bits(wanted.x())+"\t"+bits(wanted.y())+"\t"+bits(wanted.z())+"\t"+(turn==1)+"\t"+projectedSwim+
                                    "\t"+oldAir+"\t"+breathWater+"\t"+preBreathes+"\t"+priorFlags+"\t"+flags+"\t"+priorPose+"\t"+pose.wireId()+
                                    "\t"+attr+"\t"+effectCode+"\t"+String.join(";",contactText);
                            inputs.add(input);if(!emit)check(input.equals(nativeInputs.get(rows)),"exact presentation source input "+rows);
                            bodyRows.add(scene+"\t"+col+"\t"+turn+"\t"+bits(temp.x())+"\t"+bits(temp.y())+"\t"+bits(temp.z())+"\t"+
                                    bits(velocity.x())+"\t"+bits(velocity.y())+"\t"+bits(velocity.z())+"\t"+vitals.status().air()+"\t"+bits(vitals.fallDistance())+
                                    "\t"+pattern(level)+"\t"+pending(level));
                            String row=scene+"\t"+col+"\t"+turn+"\t"+random.snapshot().seed()+"\t"+levelRandom.snapshot().seed()+"\t"+String.join(";",order)+"\t"+
                                    String.join(",",levelAtSound.stream().map(cursorAtSound->Long.toString(cursorAtSound.seed())).toList());
                            if(emit)System.out.println(row);else check(row.equals(nativeRows.get(rows)),"native presentation row "+rows+"\n"+row+"\n"+nativeRows.get(rows));
                            rows++;
                        }else check(immediate.isEmpty()&&particlePackets.isEmpty()&&levelRandom.snapshot().equals(lr),"other ordinary bodies unchanged");
                        priorFlags=flags;priorPose=pose.wireId();
                        var saved=new LinkedHashMap<>(PlayerSaveFiles.withPose(vitals.snapshot(),DIM,new SavedPlayerPosition.Position(at.x(),at.y(),at.z()),
                                new SavedPlayerPosition.Rotation(0,0)).children());saved.put("Motion",vec(velocity.x(),velocity.y(),velocity.z()));saved.put("OnGround",new ByteTag((byte)0));
                        var uid=new UUID(832,scene*100+col*20+turn);files.save(uid,new CompoundTag(saved));var cold=PlayerSaveFiles.readOnly(root.resolve("players/data")).load(uid).orElseThrow().data();
                        var cv=new StockPlayVitals(cold);check(cv.status().air()==vitals.status().air()&&cv.fallDistance()==vitals.fallDistance()&&cv.effects().chain().effects().equals(vitals.effects().chain().effects())
                                &&cold.children().get("Motion").equals(vec(velocity.x(),velocity.y(),velocity.z())),"actual cold combined player state");
                        var asks=level.pendingResidentReadRows();level.settleBetweenTicks();
                        for(var r:asks){check(level.hasReadTicket(ChunkPos.unpack(r.key()),r.level()),"actual UNKNOWN");issued++;}
                        level.ageTickets(true);level.ageTickets(true);player.beginServerTick();
                    }
                    level.leave(1);level.settleBetweenTicks();for(var c:cols)check(Arrays.equals(physical.get(c),store.raw(c)),"no body terrain edits");pool(world,col,scene,0);
                }
                check(store.original.loads==loads,"no added terrain loads");
            }
        }finally{StockInsideReadOrderTest.cleanup(root);}
        check(rows==36&&surface==36&&splash>0&&swim>0&&particles>0&&stayed>0&&notices==6&&merged>0,
                "combined surface witness counts "+rows+"/"+splash+"/"+swim+"/"+particles+"/"+stayed+"/"+notices+"/"+merged);
        if(!emit)check(nativeRows.size()==rows&&nativeInputs.size()==rows,"all native rows and source inputs");
        if(emit&&args.length>2){
            Files.write(Path.of(args[1]),inputs,StandardCharsets.US_ASCII);
            Files.write(Path.of(args[2]),bodyRows,StandardCharsets.US_ASCII);
        }
        System.err.println(rows+" actual combined surface rows, "+splash+" immediate SPLASH, "+swim+" immediate SWIM, "+particles+
                " immediate particles, "+stayed+" stayed sound flushes, "+notices+" base effect notices, "+merged+
                " merged effect/body dirty rows, "+views+" body views, "+issued+" UNKNOWN");
    }
}
