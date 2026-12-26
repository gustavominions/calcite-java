package calcite.runtime;

import calcite.game.BlockPos;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.PlayParticlePackets;
import calcite.world.*;
import java.io.IOException;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.IntSupplier;
import java.util.function.IntUnaryOperator;
import java.util.random.RandomGenerator;

/** Stock random and scheduled EyeblossomBlock, and random potted transitions. */
final class LiveEyeblossoms {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int OPEN=state("open_eyeblossom"),CLOSED=state("closed_eyeblossom"),
            POTTED_OPEN=state("potted_open_eyeblossom"),POTTED_CLOSED=state("potted_closed_eyeblossom");
    private final TicketedStockLevel level;
    private final LivePlayWorld world;
    private final LiveFluidWorld fluids;
    private final IntUnaryOperator kind;
    private IntSupplier intent=()->0;
    private Consumer<PlayParticlePackets.Update> particles=unused->{};
    @FunctionalInterface interface TurnVibrations{void changed(BlockPos at,int before,int after);}
    private TurnVibrations vibrations;
    void vibrations(TurnVibrations output){vibrations=Objects.requireNonNull(output);}
    static boolean validTurn(int before,int after){return before==OPEN&&after==CLOSED||before==CLOSED&&after==OPEN;}
    private static int state(String name){return R.blockStates().decode(new StringTag("minecraft:"+name));}

    LiveEyeblossoms(TicketedStockLevel level,LivePlayWorld world,LiveFluidWorld fluids,IntUnaryOperator kind){
        this.level=Objects.requireNonNull(level);this.world=Objects.requireNonNull(world);
        this.fluids=Objects.requireNonNull(fluids);this.kind=Objects.requireNonNull(kind);
    }
    void clock(IntSupplier intent){this.intent=Objects.requireNonNull(intent);}
    void feedback(Consumer<PlayParticlePackets.Update> particles){this.particles=Objects.requireNonNull(particles);}

    /** Pinned minecraft:day timeline, default for other realms and unsupported packs. */
    static int stockIntent(String type,long ticks,boolean stockOnly){
        if(!stockOnly||!(type.equals("minecraft:overworld")||type.equals("minecraft:overworld_caves")))return 0;
        long day=Math.floorMod(ticks,24000L);
        return day>=12600&&day<23401?1:-1;
    }
    boolean randomTick(int state,BlockPos at,RandomGenerator random)throws IOException{
        if(state!=OPEN&&state!=CLOSED&&state!=POTTED_OPEN&&state!=POTTED_CLOSED)return false;
        turn(state,at,true,random);
        return true;
    }
    boolean scheduled(int state,BlockPos at,RandomGenerator random)throws IOException{
        if(state!=OPEN&&state!=CLOSED)return false;
        turn(state,at,false,random);
        return true;
    }
    private void turn(int state,BlockPos at,boolean longSound,RandomGenerator random)throws IOException{
        boolean open=state==OPEN||state==POTTED_OPEN,potted=state==POTTED_OPEN||state==POTTED_CLOSED;
        int should=intent.getAsInt();
        if(should==0||(should==1)==open)return;
        var own=level.editable(new ChunkPos(at.x()>>4,at.z()>>4));
        if(own.isEmpty())return;
        int min=own.get().world().minY(),max=own.get().world().maxYExclusive();
        // The continuation uses a native full-chunk scan. Do not commit a
        // partial propagation if its search neighborhood is not available.
        if(!potted)for(int cx=(at.x()-3)>>4;cx<=((at.x()+3)>>4);cx++)
            for(int cz=(at.z()-3)>>4;cz<=((at.z()+3)>>4);cz++)
                if(level.editable(new ChunkPos(cx,cz)).isEmpty())return;
        int replacement=open?(potted?POTTED_CLOSED:CLOSED):(potted?POTTED_OPEN:OPEN);
        Runnable finish=()->{
            if(!potted&&vibrations!=null)vibrations.changed(at,state,replacement);
            trail(at,!open,random);
            if(!potted)scan(state,at,min,max,random);
            fluids.waterSound(at,"block.eyeblossom."+(open?"close":"open")+(longSound?"_long":""),1,1);
        };
        if(!potted&&vibrations!=null)world.replaceTurnedEyeblossom(at,state,replacement,finish);
        else if(world.replace(at,replacement,3).isPresent())finish.run();
    }
    private void trail(BlockPos p,boolean open,RandomGenerator random){
        double x=p.x()+.5,y=p.y()+.5,z=p.z()+.5;
        double lifetime=.5+random.nextDouble(),vx=random.nextDouble()-.5,
                vy=random.nextDouble()+1,vz=random.nextDouble()-.5;
        var option=new PlayParticlePackets.Trail(x+vx*lifetime,y+vy*lifetime,z+vz*lifetime,
                open?16545810:6250335,(int)Math.floor(20*lifetime));
        particles.accept(new PlayParticlePackets.Update(
                new PlayParticlePackets.Particle(PlayParticlePackets.Type.TRAIL,option),
                false,false,x,y,z,0,0,0,0,0,0,1,PlayParticlePackets.Randomization.DEFAULT));
    }
    private void scan(int state,BlockPos at,int min,int max,RandomGenerator random){
        int lx=at.x()-3,hx=at.x()+3,ly=Math.max(at.y()-2,min),hy=Math.min(at.y()+2,max-1),
                lz=at.z()-3,hz=at.z()+3;
        int blockKind=kind.applyAsInt(state);
        // findBlocksIn section order x,z,y, then within section y,z,x.
        for(int sx=lx>>4;sx<=(hx>>4);sx++)for(int sz=lz>>4;sz<=(hz>>4);sz++)for(int sy=ly>>4;sy<=(hy>>4);sy++)
            for(int y=Math.max(ly,sy<<4);y<=Math.min(hy,(sy<<4)+15);y++)
                for(int z=Math.max(lz,sz<<4);z<=Math.min(hz,(sz<<4)+15);z++)
                    for(int x=Math.max(lx,sx<<4);x<=Math.min(hx,(sx<<4)+15);x++){
                        var target=new BlockPos(x,y,z);
                        if(world.state(target).orElse(-1)!=state)continue;
                        int dx=x-at.x(),dy=y-at.y(),dz=z-at.z();
                        double distance=Math.sqrt(dx*dx+dy*dy+dz*dz);
                        int least=(int)Math.floor(distance*5),most=(int)Math.floor(distance*10);
                        int delay=least+random.nextInt(most-least+1);
                        world.scheduleBlock(blockKind,target,delay,0);
                    }
    }
}
