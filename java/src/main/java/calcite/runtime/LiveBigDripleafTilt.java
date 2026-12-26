package calcite.runtime;

import calcite.game.BlockPos;
import calcite.world.VanillaWorldRegistries;

/** Scheduled BigDripleafBlock tilt progression and powered reset (not entity activation). */
final class LiveBigDripleafTilt {
    @FunctionalInterface interface Changed {void changed(BlockPos pos,int before,int after);}
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private LiveBigDripleafTilt(){}
    static String next(String tilt,boolean powered){
        if(powered)return "none";
        return switch(tilt){case "unstable"->"partial";case "partial"->"full";case "full"->"none";default->tilt;};
    }
    static int delay(String tilt){return switch(tilt){case "unstable","partial"->10;case "full"->100;default->-1;};}
    static float pitch(float draw){return draw*(1.2f-.8f)+.8f;}
    static boolean valid(int before,int after){
        if(before==after||!LiveBigDripleaf.leaf(before)||!LiveBigDripleaf.leaf(after))return false;
        String b=R.commandText(before),a=R.commandText(after);
        for(String old:new String[]{"unstable","partial","full"})if(b.contains("tilt="+old))
            return a.equals(b.replace("tilt="+old,"tilt="+next(old,false)))||a.equals(b.replace("tilt="+old,"tilt=none"));
        return false;
    }
}
