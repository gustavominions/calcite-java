package calcite.runtime;

import calcite.game.AuthoritativeMovement;
import calcite.game.Vec3;
import calcite.game.TableAtan2;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;
import calcite.wire.PlaySoundPackets;
import calcite.world.WorldgenRandom.Legacy;

/** The unmodified stock cube goals and move control; a held neutral floor, ordinary player pursuit without contact, fluid or riders. */
final class StockSlimeAi {
    private float direction,distance;
    private float nextStep=1F;
    private int directionWait,jumpWait,jumpCooldown;
    private float randomWay;
    private UUID target;
    private int unseen,attackLeft;
    private boolean aggressive;
    StockSlimeAi(float constructorYaw){direction=180F*constructorYaw/3.1415927F;}
    record Turn(float yaw,Vec3 at,Vec3 velocity,boolean ground,double fall,
                ResidentIdleAmbient.Sound jump,ResidentIdleAmbient.Sound step,UUID target,Vec3 wanted,boolean fastReadEligible,LiveItemEntities.Move bodyMove,boolean eventsAsked,boolean scalarReadsAccepted){}
    Turn step(UUID source,int id,int ticks,int size,float movementSpeed,float yaw,Vec3 at,Vec3 velocity,boolean ground,double fall,
              boolean silent,Legacy body,LiveItemEntities.World world,LiveItemEntities owner,
              Map<UUID,LiveResidentMobs.Player> players,Predicate<UUID> permitted,
              double followRange,Predicate<Vec3> isolated,boolean dying,boolean scalarOrdinary){
        // Speculate on a private copy. Never consume RNG or a control timer for a refused world read.
        double extra=jumpCooldown>0?(double)movementSpeed:0.0;
        boolean fastReady=ticks>1&&Math.abs(velocity.x())<.8&&Math.abs(velocity.z())<.8
                &&(!ground||fall==0&&distance+((float)((Math.abs(velocity.x())+Math.abs(velocity.z())+extra)*.62)+.005F)<=nextStep);
        Legacy r=Legacy.fromState(body.snapshot());
        int dir=directionWait,delay=jumpWait,cool=Math.max(0,jumpCooldown-1);
        float way=direction,randomDir=randomWay;
        UUID chosen=target;int lost=unseen,tired=attackLeft;boolean rush=aggressive;
        // Slimes have no ambient sound: only the interval draw can affect their body stream.
        if(!dying)r.nextInt(1000);
        boolean full=!dying&&(ticks<=1||((ticks+id)&1)==0);
        float speed=0F,forward=0F;
        boolean wantsJump=false,lifted=false;
        ResidentIdleAmbient.Sound hopSound=null,stepSound=null;
        var eye=new Vec3(at.x(),at.y()+.325F*size,at.z());
        if(full){
            // TargetGoal stop -> start. Keep its acquired target even if the
            // scan's vertical acquisition gate or visibility multiplier changes.
            if(chosen!=null){
                var p=players.get(chosen);
                if(p==null||!permitted.test(chosen)||squared(at,p.position())>followRange*followRange)chosen=null;
                else{
                    Boolean seen=visible(world,eye,p);
                    if(seen==null)return null;
                    if(seen)lost=0;else if(++lost>30)chosen=null;
                }
            }
            if(chosen==null){
                if(r.nextInt(5)==0){
                    double best=Double.POSITIVE_INFINITY;
                    for(var e:players.entrySet()){
                        var p=e.getValue();double within=Math.max(2,followRange*p.sight().slime());
                        if(!permitted.test(e.getKey())||Math.abs(p.position().y()-at.y())>4
                                ||squared(at,p.position())>within*within)continue;
                        double score=squared(eye,p.position());if(score>=best)continue;
                        Boolean see=visible(world,eye,p);if(see==null)return null;
                        if(see){best=score;chosen=e.getKey();}
                    }
                    if(chosen!=null)lost=0;
                }
                if(chosen==null)r.nextInt(5); // no held iron golem candidates in this cut
            }
            if(tired>0&&(chosen==null||--tired==0))tired=0;
            if(chosen!=null&&tired==0)tired=150;
            if(chosen==null&&ground){
                if(--dir<=0){dir=(40+r.nextInt(60)+1)/2;randomDir=(float)r.nextInt(360);}
                way=randomDir;rush=false;
            }
        }
        // CubeAttack runs on BOTH full and reduced goal passes. A removed
        // target on a reduced pass doesn't perform TargetGoal cleanup yet.
        if(!dying&&tired>0){
            var p=players.get(chosen);
            if(p!=null){
                double x=p.position().x()-at.x(),z=p.position().z()-at.z();
                float wanted=(float)(TableAtan2.angle(z,x)*57.2957763671875)-90F;
                yaw=turn(yaw,wanted,10F);
            }
            way=yaw;rush=size>1;
        }
        float diff=(way-yaw)%360F;
        if(diff>=180F)diff-=360F;if(diff< -180F)diff+=360F;
        float turned=dying?yaw:yaw+Math.clamp(diff,-90F,90F);
        if(!dying){if(turned<0)turned+=360F;else if(turned>360F)turned-=360F;}
        if(full){
            speed=forward=movementSpeed;
            if(ground){
                if(delay--<=0){
                    delay=10+r.nextInt(20);if(rush)delay/=3;wantsJump=true;
                    float pitch=((r.nextFloat()-r.nextFloat())*.2F+1F)*(size==1?1.4F:.8F);
                    if(!silent)hopSound=sound(size==1?"entity.slime.jump_small":"entity.slime.jump",at,.4F*size,pitch);
                }else speed=forward=0F;
            }
        }
        double vx=snap(velocity.x()),vy=snap(velocity.y()),vz=snap(velocity.z());
        if(wantsJump&&cool==0){vy=(double).42F;cool=10;lifted=true;}
        else if(!wantsJump)cool=0;
        double walk=ground?speed:.02F;
        double push=(double)forward*walk;
        double rot=(double)(turned*.017453292F);
        vx+=0.0-push*AuthoritativeMovement.tableSin(rot);
        vz+=push*AuthoritativeMovement.tableCos(rot)+0.0;vy+=0.0;
        var want=new Vec3(vx,vy,vz);
        var move=world.simpleDryFloor(at,.52F*size,.52F*size,want,ground);
        if(move==null&&!ground)move=world.simpleDryAir(at,.52F*size,.52F*size,want);
        if(move==null&&!dying)move=world.simpleDrySlimeCeiling(at,.52F*size,want,ground);
        LiveItemEntities.NativeGroundCarry scalar=null;
        if(move==null&&!dying&&scalarOrdinary&&players.isEmpty()){
            double half=(double)(.52F*size)/2;
            var box=new calcite.game.Aabb(at.x()-half,at.y(),at.z()-half,at.x()+half,at.y()+.52F*size,at.z()+half);
            if(owner.simpleCarryResidents(box,want))scalar=world.nativeGroundSlimeCarry(at,.52F*size,want,ground,lifted);
            if(scalar!=null)move=scalar.move();
        }
        if(move==null)return null;
        // Destination and peer witness queries below are proof-only. Keep
        // their private moves out of the actual body's native cache trace.
        world.freezeNativeResidentReads(move);
        var to=move.position();
        if(!isolated.test(to))return null;
        boolean on=move.onGround();double actual=to.y()-at.y();
        double down=fall+(actual<0?-actual:0);
        if(down>2.75)return null; // unusual damaging descent needs the full hurt owner
        // Native Moved.mx/mz, not requested velocity or subtracted
        // endpoint coordinates, drives f32 move_dist on a wall/corner.
        double acrossX=scalar==null?vx:scalar.displacement().x(),acrossZ=scalar==null?vz:scalar.displacement().z();
        float moved=distance+(float)(Math.sqrt(acrossX*acrossX+acrossZ*acrossZ)*(double).6F);
        float step=nextStep;
        boolean landed=on&&down>0,stepped=on&&moved>step,eventsAsked=false;
        boolean scalarReadsAccepted=false;
        if(landed||stepped){
            if(!owner.noSlimeReceivers(to))return null;
            if(stepped){
                String block=world.stockSlimeStep(to);
                if(block==null)return null;
                if(!silent)stepSound=sound(block,to,.15F,1F);
                step=(float)((int)moved+1);
            }
            if(!dying)eventsAsked=world.acceptNativeNeutralMovementEvents(source,move,at,.52F*size,.52F*size,want,stepped,landed);
            if(!eventsAsked&&(scalar!=null||!world.noSlimeReceivers(to)))return null;
        }
        // This new scalar lane must commit its actual held read witness
        // before adopting any RNG, goal or movement state. Flat/ceiling
        // owners retain their existing proof/fallback.
        if(scalar!=null){
            scalarReadsAccepted=eventsAsked||world.acceptNativeResidentReads(move,at,.52F*size,.52F*size,want,
                    new Vec3(to.x()-at.x(),to.y()-at.y(),to.z()-at.z()));
            if(!scalarReadsAccepted)return null;
        }
        float grip=(ground?.6F:1F)*.91F;
        var after=new Vec3((scalar==null?vx:move.velocity().x())*(double)grip,
                ((on?0:move.velocity().y())-.08)*(double).98F,(scalar==null?vz:move.velocity().z())*(double)grip);
        body.restore(r.snapshot());direction=way;directionWait=dir;jumpWait=delay;jumpCooldown=cool;
        distance=moved;nextStep=step;randomWay=randomDir;target=chosen;unseen=lost;attackLeft=tired;aggressive=rush;
        return new Turn(turned,to,after,on,on?0:down,hopSound,stepSound,dying?null:chosen,want,fastReady&&scalar==null&&!dying&&!landed&&!stepped&&chosen==null,move,eventsAsked,scalarReadsAccepted);
    }
    private static float turn(float a,float b,float limit){
        float d=(b-a)%360F;
        if(d>=180F)d-=360F;if(d< -180F)d+=360F;
        return a+Math.clamp(d,-limit,limit);
    }
    private static double squared(Vec3 a,Vec3 b){
        double x=a.x()-b.x(),y=a.y()-b.y(),z=a.z()-b.z();return x*x+y*y+z*z;
    }
    private static Boolean visible(LiveItemEntities.World world,Vec3 eye,LiveResidentMobs.Player player){
        var p=player.position();
        return world.stockSlimeSight(eye,new Vec3(p.x(),p.y()+player.eyes(),p.z()));
    }
    private static double snap(double n){return Math.abs(n)<.003?0:n;}
    private static ResidentIdleAmbient.Sound sound(String name,Vec3 at,float volume,float pitch){
        return new ResidentIdleAmbient.Sound(new ResidentIdleAmbient.Kind("minecraft:"+name,PlaySoundPackets.Source.HOSTILE,volume,0),at,pitch);
    }
}
