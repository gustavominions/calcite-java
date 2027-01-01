package calcite.runtime;

import calcite.game.Vec3;

/** LookControl and BodyRotationControl for an ordinary, unmounted farm animal. */
final class ResidentLookControl {
    private float head,body,lastStable,speed,maxPitch=40;
    private Vec3 target;
    private double targetY;
    private int cooldown,stableTime;
    ResidentLookControl(float yaw){this(yaw,yaw);}
    ResidentLookControl(float head,float body){this.head=head;this.body=body;}
    float bodyYaw(){return body;}
    float head(){return head;}
    void at(Vec3 feet,float eyes,float speed){at(feet,eyes,speed,40F);}
    void at(Vec3 feet,float eyes,float speed,float maxPitch){
        target=feet;targetY=feet.y()+eyes;this.speed=speed;this.maxPitch=maxPitch;cooldown=2;
    }
    float tick(Vec3 pos,float eyes,boolean navigating){
        float pitch=0;
        if(cooldown>0){
            --cooldown;
            double dx=target.x()-pos.x(),dz=target.z()-pos.z(),dy=targetY-(pos.y()+eyes);
            double horizontal=Math.sqrt(dx*dx+dz*dz);
            if(Math.abs(dx)>1e-5f||Math.abs(dz)>1e-5f)
                head+=clampTurn(ResidentRotation.direction(dz,dx)-90-head,speed);
            if(Math.abs(dy)>1e-5f||horizontal>1e-5f)
                pitch+=clampTurn(-ResidentRotation.direction(dy,horizontal),maxPitch);
        }else{
            head+=clampTurn(body-head,10);
        }
        if(navigating)head=body-clampTurn(body-head,75);
        return pitch;
    }
    void body(Vec3 from,Vec3 to,float yaw){
        double dx=to.x()-from.x(),dz=to.z()-from.z();
        if(dx*dx+dz*dz>2.5000003e-7f){
            body=yaw;head=body-clampTurn(body-head,75);
            lastStable=head;stableTime=0;
        }else if(Math.abs(head-lastStable)>15){
            lastStable=head;stableTime=0;body=head-clampTurn(head-body,75);
        }else if(++stableTime>10){
            float left=75*(1-Math.clamp((stableTime-10)/10f,0f,1f));
            body=head-clampTurn(head-body,left);
        }
    }
    private static float clampTurn(float degrees,float limit){
        degrees%=360;
        if(degrees>=180)degrees-=360;
        if(degrees< -180)degrees+=360;
        return Math.clamp(degrees,-limit,limit);
    }
}
