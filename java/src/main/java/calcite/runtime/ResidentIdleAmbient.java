package calcite.runtime;

import calcite.game.Vec3;
import calcite.wire.PlaySoundPackets;
import calcite.wire.ScalarItemStacks;
import calcite.world.WorldgenRandom;

/** CAL-158/159 ordinary Mob.baseTick ambient draw in a proven idle body turn.
 * This clock belongs to the transient body, never to entity NBT. */
final class ResidentIdleAmbient {
    record Kind(String name,PlaySoundPackets.Source source,float volume,int interval) {}
    record Sound(Kind kind,Vec3 at,float pitch) {}
    private int quiet;
    private static final Kind CHICKEN_EGG=new Kind("minecraft:entity.chicken.egg",PlaySoundPackets.Source.NEUTRAL,1F,0);
    static Sound chickenEgg(Vec3 at,float pitch){return new Sound(CHICKEN_EGG,at,pitch);}
    static Kind stock(String species,String variant){
        String name=switch(species){
            case "minecraft:cow" -> switch(variant){case "minecraft:classic"->"cow";case "minecraft:moody"->"cow_moody";default->null;};
            case "minecraft:pig" -> switch(variant){case "minecraft:classic"->"pig";case "minecraft:big"->"pig_big";case "minecraft:mini"->"pig_mini";default->null;};
            case "minecraft:chicken" -> switch(variant){case "minecraft:classic"->"chicken";case "minecraft:picky"->"chicken_picky";default->null;};
            case "minecraft:mooshroom" -> "cow"; // native fallback sound set
            case "minecraft:sheep" -> "sheep";
            case "minecraft:zombie" -> "zombie";
            case "minecraft:blaze" -> "blaze";
            default -> null;
        };
        if(name==null)return null;
        boolean hostile=species.equals("minecraft:zombie")||species.equals("minecraft:blaze");
        float volume=species.equals("minecraft:cow")||species.equals("minecraft:mooshroom")?.4F:1F;
        String sound="minecraft:entity."+name+".ambient";
        if(ScalarItemStacks.builtin().stockSoundId(sound)<0)return null;
        return new Kind(sound,hostile?PlaySoundPackets.Source.HOSTILE:PlaySoundPackets.Source.NEUTRAL,volume,hostile?80:120);
    }
    /** Native Mob's full nonlethal hurt resets the same ambient clock
     * and draws voice_pitch even where the body is silent. */
    Sound hurt(Kind kind,Vec3 at,WorldgenRandom.Legacy random,boolean silent){
        quiet=-kind.interval();
        float pitch=(random.nextFloat()-random.nextFloat())*.2F+1F;
        var hurt=new Kind(kind.name().substring(0,kind.name().length()-"ambient".length())+"hurt",kind.source(),kind.volume(),kind.interval());
        return silent?null:new Sound(hurt,at,pitch);
    }
    Sound death(Kind kind,Vec3 at,WorldgenRandom.Legacy random,boolean silent){
        float pitch=(random.nextFloat()-random.nextFloat())*.2F+1F;
        var death=new Kind(kind.name().substring(0,kind.name().length()-"ambient".length())+"death",kind.source(),kind.volume(),kind.interval());
        return silent?null:new Sound(death,at,pitch);
    }
    Sound tick(Kind kind,Vec3 at,WorldgenRandom.Legacy random,boolean silent){
        int drawn=random.nextInt(1000);
        boolean due=drawn<quiet;
        quiet++;
        if(!due)return null;
        quiet=-kind.interval();
        // Native voice_pitch is read even if Living.play suppresses a Silent body.
        float pitch=(random.nextFloat()-random.nextFloat())*.2F+1F;
        return silent?null:new Sound(kind,at,pitch);
    }
}
