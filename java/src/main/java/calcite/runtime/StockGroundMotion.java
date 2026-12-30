package calcite.runtime;

import calcite.game.AuthoritativeMovement;
import calcite.game.TableAtan2;
import calcite.game.Vec3;
import calcite.world.WorldgenRandom;

/** The native ordinary MoveControl/air-travel math, on the already
 * witnessed neutral flat body. Only the actual collision owner resolves
 * the requested displacement. */
final class StockGroundMotion {
    record Voice(WorldgenRandom.Legacy.State random,int quiet){
        static Voice initial(WorldgenRandom.Legacy.State random){return new Voice(random,0);}
    }
    record Ambient(Voice next,ResidentIdleAmbient.Sound sound){}
    static Ambient ambient(Voice before,ResidentIdleAmbient.Kind kind,Vec3 at,boolean silent){
        var random=WorldgenRandom.Legacy.fromState(before.random());
        int quiet=before.quiet();ResidentIdleAmbient.Sound sound=null;
        if(random.nextInt(1000)<quiet){
            quiet=-kind.interval();float pitch=(random.nextFloat()-random.nextFloat())*.2F+1F;
            if(!silent)sound=new ResidentIdleAmbient.Sound(kind,at,pitch);
        }else quiet++;
        return new Ambient(new Voice(random.snapshot(),quiet),sound);
    }
    record Move(float yaw,Vec3 wanted){}
    static Move control(Vec3 feet,Vec3 velocity,float yaw,boolean ground,Vec3 nav,float speed){
        // Living.ai_start_as, then ordinary MoveControl.MOVE_TO/WAIT.
        // MOVE_JUMPING is explicitly outside this flat owner.
        float forward=0F;
        if(nav!=null){
            double x=nav.x()-feet.x(),y=nav.y()-feet.y(),z=nav.z()-feet.z();
            if(y!=0)return null; // no step/jump/fall-to-another-layer witness
            if(x*x+y*y+z*z>=(double)2.5000003e-7F){
                float want=(float)(TableAtan2.angle(z,x)*57.2957763671875)-90F;
                yaw=turn(yaw,want);forward=speed;
            }
        }
        float friction=1F-(1F-.6F)*1F;
        float walk=ground?(double)friction>.6?speed*(.21600002F/(friction*friction*friction)):speed:.02F;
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
        return new Move(yaw,new Vec3(snap(velocity.x())+ax,snap(velocity.y())+0.0,snap(velocity.z())+az));
    }
    static Vec3 velocity(Vec3 asked,boolean entryGround,boolean landed,boolean noGravity){
        // Body.restitute on the complete neutral plane, Body.slow_by_block
        // has unit factor; Living applies gravity then f32 drag.
        float friction=entryGround?1F-(1F-.6F)*1F:1F;
        float across=friction*(1F-(1F-.91F)*1F),up=1F-(1F-.98F)*1F;
        return new Vec3(asked.x()*(double)across,((landed?0:asked.y())-(noGravity?0:.08))*(double)up,asked.z()*(double)across);
    }
    private static double snap(double v){return Math.abs(v)<.003?0:v;}
    private static float turn(float yaw,float want){
        float diff=(want-yaw)%360F;if(diff>=180F)diff-=360F;if(diff< -180F)diff+=360F;
        float out=yaw+Math.clamp(diff,-90F,90F);
        return out<0?out+360F:out>360F?out-360F:out;
    }
}
