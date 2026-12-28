package calcite.runtime;

import calcite.game.AuthoritativeMovement;
import calcite.game.Vec3;
import calcite.wire.PlaySoundPackets;
import calcite.world.ChunkPos;
import calcite.world.WorldgenRandom.Legacy;

/** The unmodified stock cube goals and move control; a held neutral floor, no pursuit, fluid or riders. */
final class StockSlimeAi {
    private float direction,distance;
    private float nextStep=1F;
    private int directionWait,jumpWait,jumpCooldown;
    StockSlimeAi(float constructorYaw){direction=180F*constructorYaw/3.1415927F;}
    record Turn(float yaw,Vec3 at,Vec3 velocity,boolean ground,double fall,
                ResidentIdleAmbient.Sound jump,ResidentIdleAmbient.Sound step){}
    Turn step(int id,int ticks,int size,float yaw,Vec3 at,Vec3 velocity,boolean ground,double fall,
              boolean silent,Legacy body,LiveItemEntities.World world,LiveItemEntities owner){
        // Speculate on a private copy. Never consume RNG or a control timer for a refused world read.
        Legacy r=Legacy.fromState(body.snapshot());
        int dir=directionWait,delay=jumpWait,cool=Math.max(0,jumpCooldown-1);
        float way=direction;
        // Slimes have no ambient sound: only the interval draw can affect their body stream.
        r.nextInt(1000);
        boolean full=ticks<=1||((ticks+id)&1)==0;
        float speed=0F,forward=0F;
        boolean wantsJump=false;
        ResidentIdleAmbient.Sound hopSound=null,stepSound=null;
        if(full){
            r.nextInt(5);r.nextInt(5);  // nearest player; nearest iron golem
            if(ground&&--dir<=0){dir=(40+r.nextInt(60)+1)/2;way=(float)r.nextInt(360);}
        }
        float diff=(way-yaw)%360F;
        if(diff>=180F)diff-=360F;if(diff< -180F)diff+=360F;
        float turned=yaw+Math.clamp(diff,-90F,90F);
        if(turned<0)turned+=360F;else if(turned>360F)turned-=360F;
        if(full){
            speed=forward=.2F+.1F*size;
            if(ground){
                if(delay--<=0){
                    delay=10+r.nextInt(20);wantsJump=true;
                    float pitch=((r.nextFloat()-r.nextFloat())*.2F+1F)*(size==1?1.4F:.8F);
                    if(!silent)hopSound=sound(size==1?"entity.slime.jump_small":"entity.slime.jump",at,.4F*size,pitch);
                }else speed=forward=0F;
            }
        }
        double vx=snap(velocity.x()),vy=snap(velocity.y()),vz=snap(velocity.z());
        if(wantsJump&&cool==0){vy=(double).42F;cool=10;}
        else if(!wantsJump)cool=0;
        double walk=ground?speed:.02F;
        double push=(double)forward*walk;
        double rot=(double)(turned*.017453292F);
        vx+=0.0-push*AuthoritativeMovement.tableSin(rot);
        vz+=push*AuthoritativeMovement.tableCos(rot)+0.0;vy+=0.0;
        var want=new Vec3(vx,vy,vz);
        var move=world.simpleDryFloor(at,.52F*size,.52F*size,want,ground);
        if(move==null&&!ground)move=world.simpleDryAir(at,.52F*size,.52F*size,want);
        if(move==null)return null;
        var to=move.position();
        if(!ChunkPos.containing(at.x(),at.z()).equals(ChunkPos.containing(to.x(),to.z())))return null;
        boolean on=move.onGround();double actual=to.y()-at.y();
        double down=fall+(actual<0?-actual:0);
        if(down>2.75)return null; // unusual damaging descent needs the full hurt owner
        float moved=distance+(float)(Math.sqrt(vx*vx+vz*vz)*(double).6F);
        float step=nextStep;
        boolean landed=on&&down>0,stepped=on&&moved>step;
        if(landed||stepped){
            if(!owner.noSlimeReceivers(to)||!world.noSlimeReceivers(to))return null;
            if(stepped){
                String block=world.stockSlimeStep(to);
                if(block==null)return null;
                if(!silent)stepSound=sound(block,to,.15F,1F);
                step=(float)((int)moved+1);
            }
        }
        float grip=(ground?.6F:1F)*.91F;
        var after=new Vec3(vx*(double)grip,((on?0:vy)-.08)*(double).98F,vz*(double)grip);
        body.restore(r.snapshot());direction=way;directionWait=dir;jumpWait=delay;jumpCooldown=cool;
        distance=moved;nextStep=step;
        return new Turn(turned,to,after,on,on?0:down,hopSound,stepSound);
    }
    private static double snap(double n){return Math.abs(n)<.003?0:n;}
    private static ResidentIdleAmbient.Sound sound(String name,Vec3 at,float volume,float pitch){
        return new ResidentIdleAmbient.Sound(new ResidentIdleAmbient.Kind("minecraft:"+name,PlaySoundPackets.Source.HOSTILE,volume,0),at,pitch);
    }
}
