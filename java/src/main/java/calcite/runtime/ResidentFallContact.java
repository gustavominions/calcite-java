package calcite.runtime;

import calcite.game.*;
import calcite.world.VanillaWorldRegistries;
import java.util.HashSet;
import java.util.Set;

/** Fluid contact on the actual axis-ordered pieces of an accepted resident move. */
final class ResidentFallContact {
    private static final double INNER=(double)1.0e-5F, FACE=1.0e-7;
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    // The nine entries of 26.4.1 #climbable within #fall_damage_resetting.
    // Web/berry bush have independent makeStuck effects not yet owned here.
    private static final boolean[] CLIMBABLE=climbable();
    private static final int WEB=REG.blockTypeId("minecraft:cobweb"),BERRY=REG.blockTypeId("minecraft:sweet_berry_bush"),
            POWDER=REG.blockTypeId("minecraft:powder_snow"), HONEY=REG.blockTypeId("minecraft:honey_block");
    private enum WalkMode { WATER, CLIMBABLE, LIVING, READS, CONTACT }

    private static boolean[] climbable(){
        var names=Set.of("minecraft:ladder","minecraft:vine","minecraft:scaffolding",
                "minecraft:weeping_vines","minecraft:weeping_vines_plant","minecraft:twisting_vines",
                "minecraft:twisting_vines_plant","minecraft:cave_vines","minecraft:cave_vines_plant");
        var out=new boolean[REG.blockTypeCount()];
        for(String name:names)out[REG.blockTypeId(name)]=true;
        return out;
    }
    private ResidentFallContact(){}
    static BodyKinematics.Fall after(FluidCurrents.Blocks cells,Aabb body,Vec3 ask,Vec3 moved,double prior,boolean resetsOnLand){
        return after(cells,body,ask,moved,prior,resetsOnLand,0,false);
    }
    /** Native risen adds previously recorded dry lid moves, in order, to
     * this own movement before the one landing/fall check. */
    static BodyKinematics.Fall after(FluidCurrents.Blocks cells,Aabb body,Vec3 ask,Vec3 moved,double prior,boolean resetsOnLand,
                                    double precedingDy,boolean hasPreceding){
        var before=FluidCurrents.at(cells,body,true,null);
        boolean wet=before.waterDepth()>0 || touchesWater(cells,body,ask,moved);
        return BodyKinematics.fall(prior,hasPreceding?precedingDy+moved.y():moved.y(),wet,before.lavaDepth()>0,resetsOnLand);
    }
    /** Mob.inside_walk_resolved resets the existing accumulated distance
     * at an admitted center-inside climbable contact, before check_fall_dy
     * adds this tick's downward displacement. Keep the fluid multiplier
     * (and all nonliving fall paths) unchanged. */
    static BodyKinematics.Fall afterLiving(FluidCurrents.Blocks cells,Aabb body,Vec3 feet,float width,float height,
                                          Vec3 ask,Vec3 moved,double prior,boolean resetsOnLand){
        var before=FluidCurrents.at(cells,body,true,null);
        boolean wet=before.waterDepth()>0||touchesWater(cells,body,ask,moved);
        if(!wet&&Double.doubleToRawLongBits(prior)!=0&&touchesClimbable(cells,feet,width,height,ask,moved))prior=0;
        return BodyKinematics.fall(prior,moved.y(),wet,before.lavaDepth()>0,resetsOnLand);
    }
    /** Ordinary web and age-zero berry effects share the native inside
     * iterator and last distinct contact wins. In the current owner they
     * do not implement weaving, growing berries' damage or powder freezing. */
    static LiveItemEntities.LivingFall afterLivingEffects(FluidCurrents.Blocks cells,Aabb body,Vec3 feet,float width,float height,
                                                         Vec3 ask,Vec3 moved,double prior,boolean resetsOnLand){
        return afterLivingEffects(cells,body,feet,width,height,ask,moved,prior,resetsOnLand,false);
    }
    // Native SweetBerryBushBlock hurts only where Body.moved_across.
    // The actual held NoAI stationary witness proves there is no move.
    /** Immutable endpoint cells of an already-qualified dry stationary
     * body. The enclosing held shell is validated by its actual owner.
     * No WorldChunk, fluid delegate, or holder survives this cut. */
    static final class StillTerrain {
        private final int x0,y0,z0,nx,ny,nz;
        private final int[] states;
        private final Vec3 feet;
        private final float width,height;
        private final double prior;
        private final boolean grounded;
        private StillTerrain(StillCells cells,int[] states,Vec3 feet,float width,float height,double prior,boolean grounded){
            this.x0=cells.x0;this.y0=cells.y0;this.z0=cells.z0;this.nx=cells.nx;this.ny=cells.ny;this.nz=cells.nz;
            this.states=states;this.feet=feet;this.width=width;this.height=height;this.prior=prior;this.grounded=grounded;
        }
        int state(BlockPos at){
            int x=at.x()-x0,y=at.y()-y0,z=at.z()-z0;
            if(x<0||x>=nx||y<0||y>=ny||z<0||z>=nz)
                throw new IllegalStateException("stationary resident read escaped its prepared terrain");
            return states[(z*ny+y)*nx+x];
        }
        LiveItemEntities.LivingFall contact(){
            // The real enclosing dry proof included every cell of both
            // the fluid body's inner box and the stationary inside walk.
            // Even a fluid elsewhere in a neighboring section has no
            // effect on this body. No further live-fluid query is needed.
            var still=new Vec3(0,0,0);
            var walk=new Walk(this);
            livingWalk(walk,feet,width,height,still,still);
            var fall=BodyKinematics.fall(walk.resetFall?0:prior,0,false,false,false);
            if(grounded&&fall.pendingDistance()!=0)return null;
            return new LiveItemEntities.LivingFall(fall,walk.unsupportedStick?LiveItemEntities.ResidentStuck.NONE:walk.stuck);
        }
    }
    /** Native stationary walk endpoint, captured in the same owner traversal
     * which qualifies the complete neutral shell. The array is transferred
     * once and never exposed, and the consumer uses its own source order. */
    static final class StillCells {
        final int x0,y0,z0,nx,ny,nz;
        private int[] states;
        private int recorded;
        StillCells(Vec3 feet,float width,float height){
            var box=boxAt(feet,width,height).deflate(INNER);
            x0=floor(box.minX());y0=floor(box.minY());z0=floor(box.minZ());
            nx=floor(box.maxX())-x0+1;ny=floor(box.maxY())-y0+1;nz=floor(box.maxZ())-z0+1;
            if(nx<1||ny<1||nz<1||(long)nx*ny*nz>64)
                throw new IllegalArgumentException("unbounded stationary resident endpoint");
            states=new int[nx*ny*nz];
        }
        void observe(int x,int y,int z,int state){
            x-=x0;y-=y0;z-=z0;
            if(x>=0&&x<nx&&y>=0&&y<ny&&z>=0&&z<nz){
                states[(z*ny+y)*nx+x]=state;recorded++;
            }
        }
        StillTerrain seal(Vec3 feet,float width,float height,double prior,boolean grounded){
            if(states==null||recorded!=states.length)throw new IllegalStateException("incomplete stationary resident endpoint");
            var cut=new StillTerrain(this,states,feet,width,height,prior,grounded);states=null;return cut;
        }
    }
    static LiveItemEntities.LivingFall afterStillLivingEffects(FluidCurrents.Blocks cells,Aabb body,Vec3 feet,float width,float height,double prior){
        var still=new Vec3(0,0,0);
        return afterLivingEffects(cells,body,feet,width,height,still,still,prior,false,true);
    }
    static boolean dryStickyState(int state,boolean noBerryHurt){
        if(state<=0||state>=REG.blockStates().size())return false;
        int type=REG.blockType(state);
        return type==WEB||type==BERRY&&(noBerryHurt||REG.commandText(state).equals("minecraft:sweet_berry_bush[age=0]"));
    }
    /** Native Body.moved_across uses actual position displacement and the
     * promoted f32 threshold, NOT ai_start_as's f64 snap threshold. */
    static boolean noBerryHurt(Vec3 moved){
        double x=moved.x(),z=moved.z();
        return !(x*x+z*z>0.0)||Math.abs(x)<(double).003F&&Math.abs(z)<(double).003F;
    }
    static LiveItemEntities.LivingFall afterDryInsideEffects(FluidCurrents.Blocks cells,Aabb body,Vec3 feet,float width,float height,
                                                             Vec3 wanted,Vec3 moved,double prior){
        return afterLivingEffects(cells,body,feet,width,height,wanted,moved,prior,false,noBerryHurt(moved));
    }
    static boolean stockClimbableState(int state){
        return state>0&&state<REG.blockStates().size()&&CLIMBABLE[REG.blockType(state)];
    }
    static boolean stationaryResetBlock(int state){
        if(state<=0||state>=REG.blockStates().size())return false;
        int type=REG.blockType(state);
        return CLIMBABLE[type]||type==WEB||type==BERRY;
    }
    static LiveItemEntities.LivingFall afterLivingEffectsWithLid(FluidCurrents.Blocks cells,Aabb body,Vec3 feet,float width,float height,
            Vec3 ask,Vec3 moved,double prior,boolean resetsOnLand,double precedingDy){
        return afterLivingEffects(cells,body,feet,width,height,ask,moved,prior,resetsOnLand,noBerryHurt(moved),precedingDy,true);
    }
    private static LiveItemEntities.LivingFall afterLivingEffects(FluidCurrents.Blocks cells,Aabb body,Vec3 feet,float width,float height,
                                                                  Vec3 ask,Vec3 moved,double prior,boolean resetsOnLand,boolean stillBerry){
        return afterLivingEffects(cells,body,feet,width,height,ask,moved,prior,resetsOnLand,stillBerry,0,false);
    }
    private static LiveItemEntities.LivingFall afterLivingEffects(FluidCurrents.Blocks cells,Aabb body,Vec3 feet,float width,float height,
            Vec3 ask,Vec3 moved,double prior,boolean resetsOnLand,boolean stillBerry,double precedingDy,boolean queued){
        var before=FluidCurrents.at(cells,body,true,null);
        boolean wet=before.waterDepth()>0||touchesWater(cells,body,ask,moved);
        var walk=new Walk(cells,WalkMode.LIVING,stillBerry);
        livingWalk(walk,feet,width,height,ask,moved);
        if(walk.resetFall)prior=0;
        return new LiveItemEntities.LivingFall(BodyKinematics.fall(prior,queued?precedingDy+moved.y():moved.y(),wet,before.lavaDepth()>0,resetsOnLand),
                walk.unsupportedStick?LiveItemEntities.ResidentStuck.NONE:walk.stuck);
    }
    static boolean touchesClimbable(FluidCurrents.Blocks cells,Vec3 feet,float width,float height,Vec3 ask,Vec3 moved){
        return livingWalk(new Walk(cells,WalkMode.CLIMBABLE),feet,width,height,ask,moved);
    }
    /** Honey uses the default full-cell inside shape, not its inset collider.
     * Only actual distinct cells of the accepted axis-ordered walk are offered. */
    static java.util.List<BlockPos> honeyContacts(FluidCurrents.Blocks cells,Vec3 feet,float width,float height,Vec3 asked,Vec3 moved){
        return fullCellContacts(cells,feet,width,height,asked,moved,HONEY);
    }
    /** Ordinary cactus/other full inside shapes use the same native walk. */
    static java.util.List<BlockPos> fullCellContacts(FluidCurrents.Blocks cells,Vec3 feet,float width,float height,Vec3 asked,Vec3 moved,int type){
        var out=new java.util.ArrayList<BlockPos>();var walk=new Walk(cells,WalkMode.CONTACT);
        walk.contactType=type;walk.reads=out::add;livingWalk(walk,feet,width,height,asked,moved);return out;
    }
    /** Same accepted body legs and signed cursor order as native visit_cell.
     * Native read_air/read_plain can replace a one-column walk by one read;
     * successive same-key rows have the identical four-slot/cache effect. */
    static void acceptedInsideReads(Vec3 feet,float width,float height,Vec3 ask,Vec3 moved,int minY,int maxY,
                                     NativeResidentChunkReads.Plan plan){
        var walk=new Walk(null,WalkMode.READS);
        walk.reads=pos->{if(pos.y()>=minY&&pos.y()<maxY)plan.load(pos);};
        livingWalk(walk,feet,width,height,ask,moved);
    }
    private static boolean livingWalk(Walk walk,Vec3 feet,float width,float height,Vec3 ask,Vec3 moved){
        if(moved.y()==0&&moved.x()==0&&moved.z()==0){
            var b=boxAt(feet,width,height);return walk.leg(b,b,feet,1,0);
        }
        boolean zFirst=Math.abs(ask.x())<Math.abs(ask.z());
        for(int i=0;i<3;i++){
            int axis=i==0?1:(i==1)==zFirst?2:0;
            double along=axis==0?moved.x():axis==1?moved.y():moved.z();
            if(along==0)continue;
            var next=new Vec3(feet.x()+(axis==0?along:0),feet.y()+(axis==1?along:0),feet.z()+(axis==2?along:0));
            double step=at(next,axis)-at(feet,axis);
            if(walk.left>0&&walk.leg(boxAt(feet,width,height),boxAt(next,width,height),feet,axis,step))return true;
            feet=next;
        }
        var end=boxAt(feet,width,height);
        return walk.left<=0&&walk.leg(end,end,feet,1,0);
    }
    private static Aabb boxAt(Vec3 feet,float width,float height){
        double half=width/2F;
        return new Aabb(feet.x()-half,feet.y(),feet.z()-half,feet.x()+half,feet.y()+height,feet.z()+half);
    }
    static boolean touchesWater(FluidCurrents.Blocks cells,Aabb body,Vec3 ask,Vec3 moved){
        var sweep=body.sweep(moved.x(),moved.y(),moved.z());
        boolean possible=false;
        for(int x=floor(sweep.minX())>>4;x<=(floor(sweep.maxX())>>4)&&!possible;x++)
            for(int z=floor(sweep.minZ())>>4;z<=(floor(sweep.maxZ())>>4)&&!possible;z++)
                possible=cells.hasFluidSections(x,z,floor(sweep.minY()),floor(sweep.maxY()));
        if(!possible)return false;
        var walk=new Walk(cells);
        if(moved.y()==0&&moved.x()==0&&moved.z()==0)return walk.leg(body,1,0);
        boolean zFirst=Math.abs(ask.x())<Math.abs(ask.z());
        for(int i=0;i<3;i++){
            int axis=i==0?1:(i==1)==zFirst?2:0;
            double step=axis==0?moved.x():axis==1?moved.y():moved.z();
            if(step==0)continue;
            if(walk.left>0&&walk.leg(body,axis,step))return true;
            body=shift(body,axis,step);
        }
        return walk.left<=0&&walk.leg(body,1,0);
    }
    private static final class Walk {
        final FluidCurrents.Blocks cells;
        final StillTerrain stillTerrain;
        final HashSet<BlockPos> visited=new HashSet<>();
        int left=16;
        final WalkMode mode;
        final boolean stillBerry;
        Vec3 feet;
        int contactType;
        boolean resetFall,unsupportedStick;
        java.util.function.Consumer<BlockPos> reads;
        LiveItemEntities.ResidentStuck stuck=LiveItemEntities.ResidentStuck.NONE;
        Walk(FluidCurrents.Blocks cells){this(cells,WalkMode.WATER);}
        Walk(FluidCurrents.Blocks cells,WalkMode mode){this(cells,mode,false);}
        Walk(FluidCurrents.Blocks cells,WalkMode mode,boolean stillBerry){this.cells=cells;this.mode=mode;this.stillBerry=stillBerry;this.stillTerrain=null;}
        Walk(StillTerrain stillTerrain){this.stillTerrain=stillTerrain;cells=null;mode=WalkMode.LIVING;stillBerry=true;}
        boolean leg(Aabb start,int axis,double delta){return leg(start,shift(start,axis,delta),null,axis,delta);}
        boolean leg(Aabb start,Aabb target,Vec3 feet,int axis,double delta){
            this.feet=feet;
            var end=target.deflate(INNER);
            if(delta*delta<(double)(1.0e-5F*1.0e-5F)){
                left--;
                return group(start,axis,delta,end,null);
            }
            var back=shift(end,axis,-delta);
            var seen=new HashSet<BlockPos>();
            if(group(start,axis,delta,back,seen))return true;
            // Native furthest_corner chooses the signed opposite corner of
            // the shortest axis; for a single-axis stretch these are exact.
            int sign=delta>0?1:-1;
            int kx=axis==0?1:-1,ky=axis==2?-sign:-1,kz=axis==0?-sign:axis==1?sign:1;
            var center=end.center();
            double sx=end.maxX()-end.minX(),sy=end.maxY()-end.minY(),sz=end.maxZ()-end.minZ();
            var edge=new Vec3(center.x()+sx*.5*kx,center.y()+sy*.5*ky,center.z()+sz*.5*kz);
            double corner=axis==0?edge.x():axis==1?edge.y():edge.z();
            double from=corner-delta;
            int direction=delta>0?1:-1,cell=floor(from),steps=0,last=0;
            while(true){
                cell+=direction;
                double face=direction>0?cell:cell+1.0;
                double t=(face-from)/delta;
                if(t>=1)break;
                if(t<=0)continue;
                if(++steps>=left){left-=last+1;return false;}
                int x=axis==0?cell:floor(edge.x()),y=axis==1?cell:floor(edge.y()),z=axis==2?cell:floor(edge.z());
                int ox=floor(nudge(axis==0?face:edge.x(),x)-sx*kx);
                int oy=floor(nudge(axis==1?face:edge.y(),y)-sy*ky);
                int oz=floor(nudge(axis==2?face:edge.z(),z)-sz*kz);
                int before=seen.size();
                if(group(start,axis,delta,new Aabb(x,y,z,ox,oy,oz),seen))return true;
                if(seen.size()!=before)last=steps;
            }
            if(steps+1<left){
                int before=seen.size();
                if(group(start,axis,delta,end,seen))return true;
                if(seen.size()!=before)last=steps+1;
            }
            left-=last+1;
            return false;
        }
        boolean group(Aabb body,int axis,double delta,Aabb candidates,HashSet<BlockPos> seen){
            int lx=floor(candidates.minX()),ly=floor(candidates.minY()),lz=floor(candidates.minZ());
            int nx=floor(candidates.maxX())-lx,ny=floor(candidates.maxY())-ly,nz=floor(candidates.maxZ())-lz;
            // A stationary segment uses BlockPos.betweenClosed order. The moving iterator
            // instead uses corners_toward: y outside, the major horizontal axis in the
            // middle, advancing each coordinate in its signed direction of travel.
            if(seen==null){
                for(int iz=0;iz<=nz;iz++)for(int iy=0;iy<=ny;iy++)for(int ix=0;ix<=nx;ix++)
                    if(cell(body,axis,delta,lx+ix,ly+iy,lz+iz,null))return true;
            }else{
                int wx=axis==0&&delta<0?-1:1,wy=axis==1&&delta<0?-1:1,wz=axis==2&&delta<0?-1:1;
                int sx=wx<0?lx+nx:lx,sy=wy<0?ly+ny:ly,sz=wz<0?lz+nz:lz;
                boolean zMajor=axis==2;
                int outer=zMajor?nz:nx,inner=zMajor?nx:nz;
                for(int iy=0;iy<=ny;iy++)for(int a=0;a<=outer;a++)for(int b=0;b<=inner;b++)
                    if(cell(body,axis,delta,sx+(zMajor?b:a)*wx,sy+iy*wy,sz+(zMajor?a:b)*wz,seen))return true;
            }
            return false;
        }
        boolean cell(Aabb body,int axis,double delta,int x,int y,int z,HashSet<BlockPos> seen){
            var p=new BlockPos(x,y,z);
            if(seen!=null&&!seen.add(p))return false;
            if(mode==WalkMode.READS){reads.accept(p);return false;}
            int state=stillTerrain==null?cells.state(p):stillTerrain.state(p);
            if(mode!=WalkMode.WATER){
                if(state<=0||state>=REG.blockStates().size())return false;
                int type=REG.blockType(state);
                if(mode==WalkMode.CONTACT){if(type==contactType&&visited.add(p))reads.accept(p);return false;}
                if(mode==WalkMode.CLIMBABLE){
                    // Native Inside records an ordinary tagged cell only at its
                    // first body contact, including one whose center missed.
                    return CLIMBABLE[type]&&visited.add(p)&&centerInside(feet,axis,delta,x,y,z);
                }
                if(!(CLIMBABLE[type]||type==WEB||type==BERRY||type==POWDER)||!visited.add(p))return false;
                if(CLIMBABLE[type]&&centerInside(feet,axis,delta,x,y,z))resetFall=true;
                else if(type==WEB){
                    resetFall=true;stuck=LiveItemEntities.ResidentStuck.WEB;
                }else if(type==BERRY){
                    // The age > 0 hurt branch needs a separate damage/living
                    // effect owner. Don't issue an incomplete mixed multiplier.
                    if(stillBerry||REG.commandText(state).equals("minecraft:sweet_berry_bush[age=0]")){
                        resetFall=true;stuck=LiveItemEntities.ResidentStuck.YOUNG_BERRY;
                    }else unsupportedStick=true;
                }else if(type==POWDER)unsupportedStick=true;
                return false;
            }
            var fluid=cells.fluid(state);
            if(!cells.water(fluid.id())||!visited.add(p))return false;
            double top=FluidCurrents.height(cells,p,fluid);
            return crosses(body,axis,delta,new Aabb(x,y,z,x+1.0,y+top,z+1.0));
        }
    }
    /** Native center_hits_box -> box_clip for a single axial feet segment.
     * The initial point has both faces inclusive; an entering line must
     * have 0 < scale < 1 (with the other axes' strict epsilon bounds). */
    private static boolean centerInside(Vec3 from,int axis,double delta,int x,int y,int z){
        if(from.x()>=x&&from.x()<=x+1.0&&from.y()>=y&&from.y()<=y+1.0&&from.z()>=z&&from.z()<=z+1.0)return true;
        if(Math.abs(delta)<=FACE)return false;
        double lo=axis==0?x:axis==1?y:z;
        double t=((delta>0?lo:lo+1)-at(from,axis))/delta;
        if(!(t>0&&t<1))return false;
        for(int i=0;i<3;i++)if(i!=axis){
            double low=i==0?x:i==1?y:z,point=at(from,i);
            if(!(low-FACE<point&&point<low+1+FACE))return false;
        }
        return true;
    }
    private static double at(Vec3 point,int axis){return axis==0?point.x():axis==1?point.y():point.z();}
    private static boolean crosses(Aabb body,int axis,double delta,Aabb fluid){
        var grown=fluid.inflate((body.maxX()-body.minX())*.5-FACE,(body.maxY()-body.minY())*.5-FACE,
                (body.maxZ()-body.minZ())*.5-FACE);
        var from=body.center();
        var to=new Vec3(from.x()+(axis==0?delta:0),from.y()+(axis==1?delta:0),from.z()+(axis==2?delta:0));
        if(grown.contains(from)||grown.contains(to))return true;
        if(Math.abs(delta)<=FACE)return false;
        double a=axis==0?from.x():axis==1?from.y():from.z();
        double t=((delta>0?grown.lo(axis):grown.hi(axis))-a)/delta;
        if(!(t>0&&t<1))return false;
        for(int k=0;k<3;k++)if(k!=axis){
            double v=k==0?from.x():k==1?from.y():from.z();
            if(!(v>grown.lo(k)-FACE&&v<grown.hi(k)+FACE))return false;
        }
        return true;
    }
    private static Aabb shift(Aabb b,int axis,double d){return b.move(axis==0?d:0,axis==1?d:0,axis==2?d:0);}
    private static double nudge(double at,int cell){return Math.max((float)cell+1.0e-5F,Math.min(at,cell+1.0-INNER));}
    private static int floor(double x){return (int)Math.floor(x);}
}
