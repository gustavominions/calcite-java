package calcite.runtime;

import calcite.game.Vec3;
import calcite.wire.PlayParticlePackets;
import calcite.wire.PlaySoundPackets;
import calcite.wire.ScalarItemStacks;
import java.io.IOException;
import java.util.List;
import java.util.ArrayList;
import java.util.function.LongSupplier;

/** Ordered interaction packets with their own native level audiences. */
record ResidentInteractionFeedback(List<Effect> effects,LiveItemEntities.MooshroomPublication mooshroom,List<byte[]> actorAfter) {
    ResidentInteractionFeedback(List<Effect> effects){this(effects,null,List.of());}
    ResidentInteractionFeedback {effects=List.copyOf(effects);actorAfter=List.copyOf(actorAfter);}
    ResidentInteractionFeedback withMooshroom(LiveItemEntities.MooshroomPublication publication){
        if(mooshroom!=null||publication==null)throw new IllegalStateException("mooshroom publication changed");
        return new ResidentInteractionFeedback(effects,publication,List.of());
    }
    ResidentInteractionFeedback afterShearWear(byte[] packet){
        if(mooshroom==null||!actorAfter.isEmpty())throw new IllegalStateException("mooshroom wear publication changed");
        return new ResidentInteractionFeedback(effects,mooshroom,List.of(packet));
    }
    record Effect(Vec3 at,double radius,boolean centered,boolean includeActor,byte[] packet){
        boolean reaches(Vec3 viewer,boolean actor,boolean inLevel){
            if((actor&&!includeActor)||(centered&&!inLevel))return false;
            double px=centered?Math.floor(viewer.x())+.5:viewer.x();
            double py=centered?Math.floor(viewer.y())+.5:viewer.y();
            double pz=centered?Math.floor(viewer.z())+.5:viewer.z();
            double dx=at.x()-px,dy=at.y()-py,dz=at.z()-pz;
            return dx*dx+dy*dy+dz*dz<radius*radius;
        }
    }
    /** Preserve the previous audience of the existing unrelated interactions. */
    static ResidentInteractionFeedback legacy(LiveItemEntities.ResidentSound sound){
        return sound==null?null:new ResidentInteractionFeedback(List.of(new Effect(sound.position(),16,false,false,sound.packet())));
    }
    // Native Brown MushroomCow flower interaction returns particles even
    // for a silent body or a body already holding a stew effect.
    static ResidentInteractionFeedback mooshroomShear(LiveItemEntities.ResidentSound sound,Vec3 feet,float height)throws IOException{
        var middle=new Vec3(feet.x(),feet.y()+(double)height*.5,feet.z());
        var particle=new PlayParticlePackets.Particle(PlayParticlePackets.Type.EXPLOSION,PlayParticlePackets.Simple.INSTANCE);
        var burst=new PlayParticlePackets.Update(particle,false,false,middle.x(),middle.y(),middle.z(),0,0,0,0,0,0,1,
                PlayParticlePackets.Randomization.DEFAULT);
        return new ResidentInteractionFeedback(List.of(new Effect(sound.position(),16,false,true,sound.packet()),
                new Effect(middle,32,true,true,burst.encode())));
    }
    static ResidentInteractionFeedback flower(LiveResidentMobs.MooshroomBody body,boolean fed,LongSupplier seeds)throws IOException{
        var feet=body.position();var at=new Vec3(feet.x(),feet.y()+(double)body.height()*.5,feet.z());
        var particle=fed?new PlayParticlePackets.Particle(PlayParticlePackets.Type.EFFECT,new PlayParticlePackets.Spell(-1,1)):
                new PlayParticlePackets.Particle(PlayParticlePackets.Type.SMOKE,PlayParticlePackets.Simple.INSTANCE);
        var burst=new PlayParticlePackets.Update(particle,false,false,at.x(),at.y(),at.z(),.5F,0,.5F,0,.2F,0,
                fed?4:2,PlayParticlePackets.Randomization.ALTERNATIVE_WITH_SPEED);
        var effects=new ArrayList<Effect>(2);
        effects.add(new Effect(at,32,true,true,burst.encode()));
        if(fed&&!body.silent())effects.add(sound(feet,"minecraft:entity.mooshroom.eat",2,seeds));
        return new ResidentInteractionFeedback(effects);
    }
    static ResidentInteractionFeedback stew(LiveResidentMobs.MooshroomBody body,boolean suspicious,LongSupplier seeds)throws IOException{
        return new ResidentInteractionFeedback(body.silent()?List.of():List.of(sound(body.position(),
                suspicious?"minecraft:entity.mooshroom.suspicious_milk":"minecraft:entity.mooshroom.milk",1,seeds)));
    }
    private static Effect sound(Vec3 at,String name,float volume,LongSupplier seeds)throws IOException{
        int id=ScalarItemStacks.builtin().stockSoundId(name);
        var packet=new PlaySoundPackets.At(new PlaySoundPackets.Registered(id),PlaySoundPackets.Source.NEUTRAL,
                PlaySoundPackets.Position.fromBlocks(at.x(),at.y(),at.z()),volume,1,seeds.getAsLong());
        return new Effect(at,16*Math.max(1,volume),false,true,packet.encode());
    }
}
