package calcite.runtime;

import calcite.game.AuthoritativeMovement;
import calcite.game.TableAtan2;
import calcite.game.Vec3;
import calcite.world.WorldgenRandom;

/** The native ordinary MoveControl/air-travel math, on the already
 * witnessed neutral full-cube body. Only the actual collision owner resolves
 * the requested displacement. */
final class StockGroundMotion {
    record Voice(WorldgenRandom.Legacy.State random,int quiet){
        static Voice initial(WorldgenRandom.Legacy.State random){return new Voice(random,0);}
    }
    record Ambient(Voice next,ResidentIdleAmbient.Sound sound){}
    static Ambient ambient(Voice before,ResidentIdleAmbient.Kind kind,Vec3 at,boolean silent){
        return ambient(before,kind,at,silent,1F);
    }
    static Ambient ambient(Voice before,ResidentIdleAmbient.Kind kind,Vec3 at,boolean silent,float pitchBase){
        var random=WorldgenRandom.Legacy.fromState(before.random());
        int quiet=before.quiet();ResidentIdleAmbient.Sound sound=null;
        if(random.nextInt(1000)<quiet){
            quiet=-kind.interval();float pitch=(random.nextFloat()-random.nextFloat())*.2F+pitchBase;
            if(!silent)sound=new ResidentIdleAmbient.Sound(kind,at,pitch);
        }else quiet++;
        return new Ambient(new Voice(random.snapshot(),quiet),sound);
    }
    record Jump(boolean moving,int delay){static final Jump REST=new Jump(false,0);}
    record Move(float yaw,Vec3 wanted,Jump jump,boolean lifted,boolean askedJump){}
    static Move control(Vec3 feet,Vec3 velocity,float yaw,boolean ground,Vec3 nav,float speed,Jump previous){
        return control(feet,velocity,yaw,ground,nav,speed,previous,false);
    }
    static Move control(Vec3 feet,Vec3 velocity,float yaw,boolean ground,Vec3 nav,float speed,Jump previous,boolean jumpInsideShape){
        return control(feet,velocity,yaw,ground,nav,speed,previous,jumpInsideShape,false,false);
    }
    static Move control(Vec3 feet,Vec3 velocity,float yaw,boolean ground,Vec3 nav,float speed,Jump previous,
            boolean jumpInsideShape,boolean liquid,boolean floatJump){
        // Navigation updates the destination and speed, but cannot
        // replace a retained MOVE_JUMPING before ground contact.
        float forward=0F;
        boolean jumping=false,moving=previous.moving();
        int delay=Math.max(0,previous.delay()-1);
        if(moving){
            forward=speed;
            if(ground||liquid)moving=false;
        }else if(nav!=null){
            double x=nav.x()-feet.x(),y=nav.y()-feet.y(),z=nav.z()-feet.z();
            if(x*x+y*y+z*z>=(double)2.5000003e-7F){
                float want=(float)(TableAtan2.angle(z,x)*57.2957763671875)-90F;
                yaw=turn(yaw,want);forward=speed;
                jumping=y>(double).6F&&x*x+z*z<1.0||jumpInsideShape;
                // The exact stock static shape's highest collision Y
                // may also be above the feet on a stair's low tread.
                // A full-cube lane never guesses an inside-block jump.
                moving=jumping;
            }
        }
        boolean asked=jumping||floatJump;
        boolean lifted=asked&&ground&&!liquid&&delay==0;
        if(lifted)delay=10;
        if(!asked)delay=0;
        float friction=1F-(1F-.6F)*1F;
        float walk=liquid?.02F:ground?(double)friction>.6?speed*(.21600002F/(friction*friction*friction)):speed:.02F;
        // Native relative input does not normalize this single stock
        // forward component (<= 0.25). Scale in doubles before the sine
        // multiplication, and keep native addition and f32 casts.
        double input=(double)forward;
        double ax=0,az=0;
        if(!(input*input<1e-7)){
            double push=input*(double)walk;
            double rot=(double)(yaw*.017453292F);
            ax=0.0-push*(double)AuthoritativeMovement.tableSin(rot);
            az=push*(double)AuthoritativeMovement.tableCos(rot)+0.0;
        }
        double vy=snap(velocity.y());
        if(lifted)vy=Math.max(vy,(double).42F);
        if(asked&&liquid)vy+=(double).04F;
        return new Move(yaw,new Vec3(snap(velocity.x())+ax,vy+0.0,snap(velocity.z())+az),new Jump(moving,delay),lifted,asked);
    }
    static Vec3 velocity(Vec3 carried,boolean entryGround,boolean noGravity){
        // Body.restitute on the complete neutral plane, Body.slow_by_block
        // has unit factor; Living applies gravity then f32 drag.
        float friction=entryGround?1F-(1F-.6F)*1F:1F;
        float across=friction*(1F-(1F-.91F)*1F),up=1F-(1F-.98F)*1F;
        return new Vec3(carried.x()*(double)across,(carried.y()-(noGravity?0:.08))*(double)up,carried.z()*(double)across);
    }
    private static double snap(double v){return Math.abs(v)<.003?0:v;}
    private static float turn(float yaw,float want){
        float diff=(want-yaw)%360F;if(diff>=180F)diff-=360F;if(diff< -180F)diff+=360F;
        float out=yaw+Math.clamp(diff,-90F,90F);
        return out<0?out+360F:out>360F?out-360F:out;
    }
}
