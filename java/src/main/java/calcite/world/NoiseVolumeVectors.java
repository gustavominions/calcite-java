package calcite.world;

/** Core remains Java 21 standard-library-only. The local incubator
 * provider is loaded once, only for the explicit optional experiment. */
final class NoiseVolumeVectors {
    static final int LANES=8;
    static final boolean COUNT=Boolean.getBoolean("calcite.countNativeNoiseVectors");
    static final Kernel KERNEL=load();

    interface Kernel {
        boolean available();
        /** Use full independent Y-lane blocks. Return the first
         * unprocessed scalar lane (tail or unsupported input). */
        int addRun(float[] out,byte[] mask,int off,float[] yr,float[] ay,int start,int end,
                   float amp,float ax,float az,
                   float d000,float d100,float d010,float d110,float d001,float d101,float d011,float d111,
                   float y000,float y100,float y010,float y110,float y001,float y101,float y011,float y111);
    }

    private static Kernel load(){
        if(!Boolean.getBoolean("calcite.referenceNativeNoiseVectors")
                ||ModuleLayer.boot().findModule("jdk.incubator.vector").isEmpty())return null;
        try{
            var provider=Class.forName("calcite.world.Jdk21NoiseVolumeVectors",true,NoiseVolumeVectors.class.getClassLoader())
                    .asSubclass(Kernel.class).getDeclaredConstructor().newInstance();
            return provider.available()?provider:null;
        }catch(ReflectiveOperationException|LinkageError unavailable){
            // Optional jar/module missing or ABI-incompatible: no
            // vector call has started and the scalar owner remains.
            return null;
        }
    }
    private NoiseVolumeVectors(){}
}
