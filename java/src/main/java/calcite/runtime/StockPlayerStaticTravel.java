package calcite.runtime;

import calcite.game.Aabb;
import calcite.game.AuthoritativeMovement;
import calcite.game.BlockPos;
import calcite.game.InsideTraversal;
import calcite.game.MovementShapeCatalog;
import calcite.game.PlayerPose;
import calcite.game.ShapeCollision;
import calcite.game.Vec3;
import calcite.world.ChunkPos;
import calcite.world.VanillaWorldRegistries;
import calcite.world.WorldChunk;
import java.io.IOException;

/** Ordinary standing player on a certified dry static stone/slab/stair
 * shape shell. The real held player collider owns support and step-up,
 * not a bounding-box substitution, waypoint or client move. */
final class StockPlayerStaticTravel {
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final int STONE=REG.blockTypeId("minecraft:stone"),
            SLAB=REG.blockTypeId("minecraft:stone_slab"),STAIR=REG.blockTypeId("minecraft:stone_stairs"),SAND=REG.blockTypeId("minecraft:soul_sand"),
            SOIL=REG.blockTypeId("minecraft:soul_soil");
    private static final Aabb CUBE=new Aabb(0,0,0,1,1,1),
            BOTTOM=new Aabb(0,0,0,1,.5,1),TOP=new Aabb(0,.5,0,1,1,1);
    private static final class Facts {
        static final MovementShapeCatalog SHAPES=shapes();
        static final byte[] MATERIAL=classes();
        private static MovementShapeCatalog shapes(){
            try{return MovementShapeCatalog.builtin();}
            catch(IOException unavailable){throw new java.io.UncheckedIOException(unavailable);}
        }
        private static byte[] classes(){
            var out=new byte[SHAPES.stateCount()];
            if(!SHAPES.pinnedStock())return out;
            for(int state=1;state<out.length;state++){
                int block=REG.blockType(state);
                if(block!=STONE&&block!=SLAB&&block!=STAIR)continue;
                var boxes=SHAPES.byState(state).boxes();
                if(!SHAPES.factors(block).equals(MovementShapeCatalog.BlockFactors.DEFAULT)||
                        LiveItemPhysics.staticDryCushionOutline(SHAPES,REG,state)==null)continue;
                if(block==STONE){
                    if(boxes.size()==1&&boxes.getFirst().equals(CUBE))out[state]=1;
                }else if(block==SLAB){
                    if(boxes.size()==1&&(boxes.getFirst().equals(BOTTOM)||boxes.getFirst().equals(TOP)||boxes.getFirst().equals(CUBE)))out[state]=2;
                }else{
                    // Every actual pinned stair cuboid, including inner
                    // and outer corner states; never the outline union.
                    if(boxes.size()<2||boxes.size()>8)continue;
                    boolean half=true;
                    for(var b:boxes)half&=halfGrid(b.minX())&&halfGrid(b.minY())&&halfGrid(b.minZ())
                            &&halfGrid(b.maxX())&&halfGrid(b.maxY())&&halfGrid(b.maxZ());
                    if(half)out[state]=2;
                }
            }
            return out;
        }
    }
    private static boolean halfGrid(double x){return x==0||x==.5||x==1;}
    private static int floor(double x){return (int)Math.floor(x);}
    private static int kind(int state){
        return state>0&&state<Facts.MATERIAL.length?Facts.MATERIAL[state]:0;
    }
    // Soul sand has a lower actual collision top and speed factor .4F;
    // soul soil is a neutral unit cube, but a different registered step.
    // These are dry-body-only material facts, not water/static admission.
    private static final class Souls {
        static final int SAND_STATE=verified("minecraft:soul_sand",SAND,
                new MovementShapeCatalog.BlockFactors(.6F,.4F,1F,0F,0F),new Aabb(0,0,0,1,.875,1));
        static final int SOIL_STATE=verified("minecraft:soul_soil",SOIL,MovementShapeCatalog.BlockFactors.DEFAULT,CUBE);
        private static int verified(String name,int block,MovementShapeCatalog.BlockFactors factors,Aabb box){
            int state=REG.blockStates().decode(new calcite.wire.NbtCodec.StringTag(name));
            return Facts.SHAPES.pinnedStock()&&state>0&&state<Facts.MATERIAL.length
                    &&REG.blockType(state)==block&&Facts.SHAPES.factors(block).equals(factors)
                    &&Facts.SHAPES.byState(state).boxes().equals(java.util.List.of(box))?state:-1;
        }
    }
    private static int soul(int state){
        return state>0?(state==Souls.SAND_STATE?1:state==Souls.SOIL_STATE?2:0):0;
    }
    private static boolean inert(int state){return state==0||kind(state)!=0||soul(state)!=0;}
    /** Same pinned neutral dry shape source, not a new wet collider. */
    static boolean drawnStone(int state){return kind(state)!=0;}
    /** Stock dry/waterlogged shape twins must have the identical pinned
     * individual collider geometry. Double waterlogged slabs do not occur
     * on the ordinary stock block source and are not admitted. */
    private static final class WetFacts {
        static final boolean[] MATERIAL=classes();
        private static boolean[] classes(){
            var wet=new boolean[Facts.MATERIAL.length];
            var dry=new java.util.HashMap<String,Integer>();
            for(int state=1;state<wet.length;state++)if(kind(state)==2&&!Facts.SHAPES.byState(state).boxes().equals(java.util.List.of(CUBE)))
                dry.put(REG.commandText(state),state);
            for(int state=1;state<wet.length;state++){
                int block=REG.blockType(state);if(block!=SLAB&&block!=STAIR)continue;
                var key=REG.commandText(state);if(!key.contains("waterlogged=true"))continue;
                var twin=dry.get(key.replace("waterlogged=true","waterlogged=false"));
                wet[state]=twin!=null&&Facts.SHAPES.byState(state).boxes().equals(Facts.SHAPES.byState(twin).boxes());
            }
            return wet;
        }
    }
    static boolean wetStone(int state){return state>0&&state<WetFacts.MATERIAL.length&&WetFacts.MATERIAL[state];}
    static boolean neutralStone(int state){return drawnStone(state)||wetStone(state);}
    static boolean colliderOverlap(Aabb body,int state,int x,int y,int z){return overlaps(body,state,x,y,z);}
    private static AuthoritativeMovement.StaticDryMaterial material(int state){
        return state==0?AuthoritativeMovement.StaticDryMaterial.AIR:
                kind(state)!=0?AuthoritativeMovement.StaticDryMaterial.STONE:
                soul(state)==1?AuthoritativeMovement.StaticDryMaterial.SOUL_SAND:
                soul(state)==2?AuthoritativeMovement.StaticDryMaterial.SOUL_SOIL:AuthoritativeMovement.StaticDryMaterial.UNPROVED;
    }
    private static boolean overlaps(Aabb body,int state,int x,int y,int z){
        if(state==0)return false;
        for(var box:Facts.SHAPES.byState(state).boxes())
            if(body.intersects(box.move(x,y,z)))return true;
        return false;
    }

    static StockPlayerTravel.Turn begin(StockPlayerTravel.Source source,int entity,
            AuthoritativeMovement.Snapshot snapshot,TicketedStockLevel level)throws IOException{
        return begin(source,entity,snapshot,level,()->{},null,false,false);
    }

    static StockPlayerTravel.Turn begin(StockPlayerTravel.Source source,int entity,
            AuthoritativeMovement.Snapshot snapshot,TicketedStockLevel level,Runnable dryBase,
            NativeResidentChunkReads.Plan prefix,boolean sprintSource,boolean wetExit)throws IOException{
        var motion=source.motion();
        var pose=snapshot.profile().body().pose();
        boolean shortExit=wetExit&&pose==PlayerPose.SWIMMING&&motion.stockSwimPose();
        if(source.level()!=level||!motion.snapshot().equals(snapshot)||!level.stockDryPlayerTravelReady(entity,snapshot)
                ||!motion.knownDryServerEmission()||motion.stockSprintSeen()!=sprintSource||motion.stockShift()
                ||pose!=PlayerPose.STANDING&&!shortExit
                ||source.random()!=null&&!source.random().precise()
                ||sprintSource&&(source.random()==null||snapshot.profile().mode()!=AuthoritativeMovement.Mode.SURVIVAL))return null;
        var wanted=motion.heldDryServerVector(sprintSource,wetExit);if(wanted==null)return null;
        var feet=snapshot.position();var box=snapshot.box();
        // Old short body still owns the travel and inside leg. Certify the
        // complete standing envelope too, for its actual final pose query.
        var poseBox=shortExit?PlayerPose.STANDING.box(feet,1F):box;
        var shell=LiveItemEntities.dryCarryShell(poseBox.sweep(wanted.x(),wanted.y(),wanted.z()));
        var column=ChunkPos.containing(feet.x(),feet.z());
        if(!ChunkPos.containing(shell.minX(),shell.minZ()).equals(column)||
                !ChunkPos.containing(shell.maxX(),shell.maxZ()).equals(column)||!source.border().contains(shell)
                ||!source.items().stockPlayerAirTravelEmpty(poseBox,wanted))return null;
        var held=level.editable(column).orElse(null);long publication=level.fullResidencyOrder(column);
        if(held==null||publication==0)return null;
        var world=held.world();
        int x0=floor(shell.minX()),y0=floor(shell.minY()),z0=floor(shell.minZ()),
                x1=floor(shell.maxX()),y1=floor(shell.maxY()),z1=floor(shell.maxZ());
        if(y0<world.minY()||y1>=world.maxYExclusive())return null;
        var inner=box.deflate(ShapeCollision.EPSILON);
        boolean partial=false;
        for(int z=z0;z<=z1;z++)for(int y=y0;y<=y1;y++)for(int x=x0;x<=x1;x++){
            int state=world.block(x&15,y,z&15);
            if(!inert(state)||overlaps(inner,state,x,y,z))return null;
            // Keep sprint, fluid exit and all preexisting gates unchanged.
            // The native current dry material owner requires no soul-speed
            // enchantment; enclosing stock equipment owner rejects it.
            int soul=soul(state);
            if(soul!=0&&(sprintSource||wetExit))return null;
            partial|=kind(state)==2||soul!=0;
        }
        if(!partial)return null; // no replacement of unrelated air/full-cube owners
        var plan=prefix==null?new NativeResidentChunkReads.Plan(k->level.fullResidencyOrder(ChunkPos.unpack(k))):prefix;
        StockPlayerSprintParticle particle=null;
        if(sprintSource){
            particle=StockPlayerSprintParticle.plan(source,snapshot,wetExit,plan);
            if(particle==null)return null;
            plan=StockPlayerWaterTravel.dryCurrentReads(source,snapshot,level,plan);
            if(plan==null)return null;
        }
        var shape=motion.prepareHeldStaticDryTravel(at->{
            if(at.chunk().pack()!=column.pack()||at.x()<x0||at.x()>x1||at.y()<y0||at.y()>y1||at.z()<z0||at.z()>z1)
                return AuthoritativeMovement.StaticDryMaterial.UNPROVED;
            return material(world.block(at.x()&15,at.y(),at.z()&15));
        },sprintSource,wetExit);
        if(shape==null)return null;
        var body=shape.body();var end=body.end();
        // Actual native update_pose first checks the swimming fit and
        // then the desired standing fit. Standing contains swimming for
        // this exact ordinary scale, so proving it covers both queries.
        var endBox=PlayerPose.STANDING.box(end,1F).deflate(ShapeCollision.EPSILON);
        // No clipped initial/final deep overlap: the actual native
        // escape/push or changing shapes are not owned by this lane.
        if(!shell.contains(new Vec3(endBox.minX(),endBox.minY(),endBox.minZ()))||!shell.contains(new Vec3(endBox.maxX(),endBox.maxY(),endBox.maxZ()))){
            body.close();return null;
        }
        for(int z=floor(endBox.minZ());z<=floor(endBox.maxZ());z++)
            for(int y=floor(endBox.minY());y<=floor(endBox.maxY());y++)
                for(int x=floor(endBox.minX());x<=floor(endBox.maxX());x++)
                    if(overlaps(endBox,world.block(x&15,y,z&15),x,y,z)){body.close();return null;}
        if(body.stepped()&&(source.step()==null||!source.items().stockPlayerStepEmpty(end))){body.close();return null;}
        var at=new BlockPos(floor(feet.x()),floor(feet.y()),floor(feet.z()));plan.load(at);
        if(body.stepped()){
            int x=floor(end.x()),z=floor(end.z());
            for(int cx=(x-16)>>4;cx<=(x+16)>>4;cx++)for(int cz=(z-16)>>4;cz<=(z+16)>>4;cz++)
                plan.peek(new BlockPos(cx<<4,0,cz<<4));
            plan.load(at);
        }
        if(level.fullResidencyOrder(column)!=publication||!level.acceptResidentReads(plan)){body.close();return null;}
        StockPlayerTravel.Turn turn=null;
        try{
            var random=source.random();
            if(particle!=null)particle.consume(random);
            dryBase.run();
            try(var bodyRandom=random!=null&&random.available()?random.lendBody():null){
                body.bodyBack();
                if(bodyRandom!=null)bodyRandom.bodyBack();
            }
            turn=new StockPlayerTravel.Turn(source,body,entity,shape.asked());
            if(!snapshot.position().equals(motion.snapshot().position()))turn.publishView();
            if(shape.audible())source.step().accept(new StockPlayerTravel.Step(end,entity,shape.steppedMaterial().sound()));
            return turn;
        }catch(RuntimeException failure){
            if(turn!=null)turn.close();else body.close();
            if(sprintSource)source.random().unproved();
            throw failure;
        }
    }

    /** Axis-dependent native inside path for the actual resolved body.
     * Plain stone shapes have no native inside effect; read them in the
     * source order anyway. Caller owns the same standing shell and
     * closed/empty STEP receiver proof. Never generalize to client input. */
    static boolean inside(TicketedStockLevel level,Vec3 from,Vec3 to,Vec3 asked,WorldChunk world,
                          NativeResidentChunkReads.Plan plan,NativeResidentChunkReads.Plan walk,PlayerPose pose,boolean ownedSwim){
        if(pose!=PlayerPose.STANDING&&(!ownedSwim||pose!=PlayerPose.SWIMMING))return false;
        double dx=to.x()-from.x(),dy=to.y()-from.y(),dz=to.z()-from.z();
        var column=ChunkPos.containing(to.x(),to.z());
        Vec3 p=from;
        int left=16;
        if(dx==0&&dy==0&&dz==0){
            left=leg(level,walk,column,world,from,to,pose,left);
        }else{
            boolean zFirst=Math.abs(asked.x())<Math.abs(asked.z());
            for(int i=0;i<3;i++){
                int axis=i==0?1:(i==1)==zFirst?2:0;
                double along=axis==0?dx:axis==1?dy:dz;
                if(along==0)continue;
                var q=new Vec3(p.x()+(axis==0?along:0),p.y()+(axis==1?along:0),p.z()+(axis==2?along:0));
                left=leg(level,walk,column,world,p,q,pose,left);if(left<0)return false;
                p=q;
            }
        }
        if(left<0)return false;
        NativeInsideReads.append(level,plan,walk,from,to,pose.width(1F),pose.height(1F),world.minY(),world.maxYExclusive());
        return true;
    }
    private static int leg(TicketedStockLevel level,NativeResidentChunkReads.Plan walk,ChunkPos column,
                           WorldChunk world,Vec3 from,Vec3 to,PlayerPose pose,int left){
        var met=InsideTraversal.intersected(from,to,pose.box(to,1F).deflate((double)1e-5F));
        if(met.ends().size()>left)return -1;
        for(var hit:met.met()){
            var at=hit.position();
            if(at.chunk().pack()!=column.pack()||at.y()<world.minY()||at.y()>=world.maxYExclusive()||
                    !inert(level.block(at).orElse(-1)))return -1;
            walk.load(at);
        }
        return left-met.ends().size();
    }
}
