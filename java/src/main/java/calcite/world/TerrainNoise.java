package calcite.world;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/** Deterministic terrain-noise building blocks; not a complete dimension generator. */
public final class TerrainNoise {
    public enum RandomKind {
        LEGACY, XOROSHIRO;
        WorldgenRandomBits source(long seed) {
            return this == LEGACY ? new WorldgenRandom.Legacy(seed) : new WorldgenRandom.Xoroshiro(seed);
        }
    }
    public enum Normalization { DISABLED, ENABLED, LEGACY }
    public record Range(float min, float max) {}
    public record Volume(int width, int height, int depth, int x, int y, int z, int stepX, int stepY, int stepZ) {
        public Volume {
            if (width <= 0 || height <= 0 || depth <= 0 || stepX <= 0 || stepY <= 0 || stepZ <= 0 ||
                    width > 65536 || height > 65536 || depth > 65536 || (long) width*height*depth > 65536)
                throw new IllegalArgumentException("invalid noise volume");
        }
        int size() { return width*height*depth; }
    }
    public record NormalParameters(double amplitude, int firstOctave, int octaves, Normalization normalization, List<Double> modifiers) {
        public NormalParameters {
            modifiers = List.copyOf(modifiers);
            if (!(amplitude >= (double) 0.00001f && amplitude <= 1e6) || firstOctave < -32 || firstOctave > 32
                    || octaves < 1 || octaves > 32 || modifiers.size() != 0 && modifiers.size() != octaves)
                throw new IllegalArgumentException("invalid normal noise parameters");
            for (double d : modifiers) if (!(d >= 0.0 && d <= 1e6))
                throw new IllegalArgumentException("invalid normal noise amplitude modifier");
        }
        double modifier(int n) { return modifiers.isEmpty() ? 1.0 : modifiers.get(n); }
    }

    private enum Mode { PERLIN, SMEARED, SIMPLEX, STACK }
    private record Layer(NoiseLattice lattice, double frequency, float amplitude, double fudge) {}
    private record Octave(int index, double frequency, double amplitude) {}
    private static final double INPUT_FACTOR = 1.0181268882175227, TARGET_DEVIATION = 0.3333333333333333;
    private static final double LAYER_DEVIATION = 0.2702247831245211, SQRT2 = 1.4142135623730951;
    private final Mode mode;
    private final NoiseLattice direct;
    // Native Stack's fixed layer sequence: the seeded owner never changes it.
    // Array iteration creates no per-sample iterator or virtual List.get.
    private static final Layer[] NO_LAYERS=new Layer[0];
    private final Layer[] layers;
    private final boolean smeared;
    private final double fudge;
    private final Range range, parametersRange;

    private TerrainNoise(Mode mode, WorldgenRandomBits random, boolean discardOffset, double fudge) {
        this.mode = mode;
        direct = new NoiseLattice(random, discardOffset);
        layers = NO_LAYERS;
        smeared = mode == Mode.SMEARED;
        this.fudge = fudge;
        range = symmetric(smeared ? (float) (Math.abs(fudge)+2.0) : 2f);
        parametersRange = null;
    }

    private TerrainNoise(List<Layer> layers, boolean smeared, Range parametersRange) {
        mode = Mode.STACK;
        direct = null;
        this.layers = layers.toArray(Layer[]::new);
        this.smeared = smeared;
        fudge = 0.0;
        float min=0f, max=0f;
        for (Layer l : this.layers) {
            float magnitude = smeared ? (float) (Math.abs(l.fudge)+2.0) : 2f;
            float reach = magnitude * Math.abs(l.amplitude);
            min += -reach;
            max += reach;
        }
        range = new Range(min, max);
        this.parametersRange = parametersRange;
    }

    public static TerrainNoise perlin(RandomKind random, long seed) { return new TerrainNoise(Mode.PERLIN, random.source(seed), false, 0.0); }
    public static TerrainNoise smeared(RandomKind random, long seed, double fudge) { return new TerrainNoise(Mode.SMEARED, random.source(seed), false, fudge); }
    public static TerrainNoise simplex(RandomKind random, long seed, boolean discardOffset) { return new TerrainNoise(Mode.SIMPLEX, random.source(seed), discardOffset, 0.0); }

    static TerrainNoise simplex(WorldgenRandomBits random, boolean discardOffset) {
        return new TerrainNoise(Mode.SIMPLEX, random, discardOffset, 0.0);
    }

    public static TerrainNoise fbm(RandomKind randomKind, long seed, int firstOctave, double smear, double valueFactor) {
        return fbm(randomKind.source(seed), firstOctave, smear, valueFactor);
    }

    static TerrainNoise fbm(WorldgenRandomBits random, int firstOctave, double smear, double valueFactor) {
        if (firstOctave > 0) throw new IllegalArgumentException("firstOctave>0");
        if (firstOctave < -1023) throw new IllegalArgumentException("too many noise octaves");
        int octaves = 1-firstOctave;
        double frequency = 1.0, amp = valueFactor/(pow2(octaves)-1.0);
        var layers = new ArrayList<Layer>();
        for (int i=0; i<octaves; i++) {
            layers.add(new Layer(new NoiseLattice(random,false), frequency, (float) amp, smear*frequency));
            frequency *= 0.5;
            amp *= 2.0;
        }
        return new TerrainNoise(layers,true,null);
    }

    public static TerrainNoise normal(RandomKind randomKind, long seed, NormalParameters params, boolean legacyNether) {
        return normal(randomKind.source(seed), params, legacyNether);
    }

    static TerrainNoise normal(WorldgenRandomBits random, NormalParameters params, boolean legacyNether) {
        var octaves = new ArrayList<Octave>();
        double frequency = pow2(params.firstOctave), amp = params.amplitude;
        if (params.normalization != Normalization.DISABLED)
            amp *= pow2(params.octaves-1)/(pow2(params.octaves)-1.0);
        int low = Integer.MAX_VALUE, high = Integer.MIN_VALUE;
        for (int i=0; i<params.octaves; i++) {
            double m = params.modifier(i);
            if (m != 0.0) {
                octaves.add(new Octave(params.firstOctave+i, frequency, amp*m));
                low = Math.min(low,i); high = Math.max(high,i);
            }
            frequency *= 2;
            amp *= 0.5;
        }
        double target=octaves.stream().mapToDouble(o->Math.abs(o.amplitude)).sum(), variance=0.0;
        for (Octave o : octaves) {
            double deviation = LAYER_DEVIATION*Math.abs(o.amplitude);
            variance += deviation*deviation;
        }
        double deviation = Math.sqrt(variance);
        double factor = deviation == 0.0 ? 0.0 : target*TARGET_DEVIATION/(deviation*SQRT2);
        if (params.normalization == Normalization.LEGACY && factor != 0.0) {
            double old = params.amplitude*0.5*TARGET_DEVIATION/(0.1*(1.0+1.0/(high-low+1)));
            target *= old/factor;
            factor = old;
        }
        Range paramsRange = symmetric((float) (target*TARGET_DEVIATION*6.0));
        var layers = new ArrayList<Layer>();
        if (legacyNether) {
            float amplitude = (float) (factor*params.amplitude);
            legacyLayers(random, params, layers, 1.0, amplitude);
            legacyLayers(random, params, layers, INPUT_FACTOR, amplitude);
        } else {
            Function<String, WorldgenRandomBits> first = positional(random), second = positional(random);
            for (Octave o : octaves) {
                String label = "octave_" + o.index;
                float amplitude = (float) (factor*o.amplitude);
                layers.add(new Layer(new NoiseLattice(first.apply(label),false),o.frequency,amplitude,0.0));
                layers.add(new Layer(new NoiseLattice(second.apply(label),false),o.frequency*INPUT_FACTOR,amplitude,0.0));
            }
        }
        return new TerrainNoise(layers,false,paramsRange);
    }

    private static void legacyLayers(WorldgenRandomBits random, NormalParameters p, List<Layer> out, double scale, float amplitude) {
        int zero=-p.firstOctave, count=p.octaves, made=0, wanted=0;
        NoiseLattice[] levels = new NoiseLattice[count];
        NoiseLattice root = new NoiseLattice(random,false);
        if (zero>=0 && zero<count && p.modifier(zero)!=0.0) { levels[zero]=root; made++; }
        for (int i=zero-1; i>=0; i--) {
            if (i<count && p.modifier(i)!=0.0) { levels[i]=new NoiseLattice(random,false); made++; }
            else random.consume(262);
        }
        for (int i=0; i<count; i++) if (p.modifier(i)!=0.0) wanted++;
        if (made!=wanted) throw new IllegalStateException("Failed to create correct number of noise levels for given non-zero amplitudes");
        if (zero<count-1) throw new IllegalArgumentException("Positive octaves are temporarily disabled");
        double frequency=pow2(-zero), amp=pow2(count-1)/(pow2(count)-1.0);
        for (int i=0; i<count; i++) {
            if (levels[i]!=null) out.add(new Layer(levels[i],frequency*scale,(float) (amp*p.modifier(i))*amplitude,0.0));
            frequency *= 2;
            amp *= 0.5;
        }
    }

    private static Function<String, WorldgenRandomBits> positional(WorldgenRandomBits random) {
        if (random instanceof WorldgenRandom.Legacy legacy) return legacy.forkPositional()::fromHashOf;
        return ((WorldgenRandom.Xoroshiro) random).forkPositional()::fromHashOf;
    }
    private static double pow2(int n) { return Math.scalb(1.0,n); }
    private static Range symmetric(float radius) { return new Range(-radius,radius); }
    public Range range() { return range; }
    public Range normalParametersRange() { return parametersRange; }

    /** Native Noise.export_flat_pt (simplex carries only x/y offsets). */
    int nativeLayerCount(){return mode==Mode.STACK?layers.length:1;}

    List<NativeNoiseLayers.Layer> nativeLayers() {
        if(mode==Mode.STACK)return java.util.Arrays.stream(layers).map(l->l.lattice.nativeLayer(l.frequency,l.amplitude,l.fudge,false)).toList();
        return List.of(direct.nativeLayer(1.0,1f,fudge,mode==Mode.SIMPLEX));
    }

    public float sample(double x,double y,double z) {
        if (mode==Mode.SIMPLEX) return direct.simplex(x,y,z);
        if (mode!=Mode.STACK) return direct.perlin(x,y,z,smeared,fudge,false);
        float result=0f;
        for (Layer l : layers)
            result += l.amplitude*l.lattice.perlin(x*l.frequency,y*l.frequency,z*l.frequency,smeared,l.fudge,false);
        return result;
    }

    public float sample(double x,double z) {
        if (mode==Mode.SIMPLEX) return direct.simplex(x,z);
        if (mode!=Mode.STACK)
            return direct.perlin(NoiseLattice.wrap(x),0,NoiseLattice.wrap(z),smeared,fudge,false);
        float result=0f;
        for (Layer l : layers)
            result += l.amplitude*l.lattice.perlin(NoiseLattice.wrap(x*l.frequency),0,NoiseLattice.wrap(z*l.frequency),smeared,l.fudge,false);
        return result;
    }

    /** Two-dimensional simplex sample without narrowing its result to float. */
    public double simplexSample(double x,double z) {
        if(mode!=Mode.SIMPLEX)throw new IllegalStateException("not simplex noise");
        return direct.simplexExact(x,z);
    }

    /** Point from a volume; scaling and gradients use the original volume arithmetic. */
    float volumePoint(int bx,int by,int bz,double xz,double ys,float amplitude) {
        return volumePoint(bx,by,bz,xz,ys,amplitude,true);
    }

    // The three-dimensional volume path adds gradient components in X/Y/Z order.
    float volumePoint3d(int bx,int by,int bz,double xz,double ys,float amplitude) {
        return volumePoint(bx,by,bz,xz,ys,amplitude,false);
    }

    private float volumePoint(int bx,int by,int bz,double xz,double ys,float amplitude,boolean xzFirst) {
        if (mode==Mode.SIMPLEX) return amplitude*direct.simplex(bx*xz,by*ys,bz*xz);
        if (mode!=Mode.STACK) return amplitude*direct.perlin(bx*xz,by*ys,bz*xz,smeared,fudge,xzFirst);
        float result=0f;
        for (Layer l : layers) result += (amplitude*l.amplitude)*l.lattice.perlin(bx*(xz*l.frequency),
                by*(ys*l.frequency),bz*(xz*l.frequency),smeared,l.fudge,xzFirst);
        return result;
    }

    /** Finite ordinary normal lattice proof for the authenticated stock
     * cave min bound. Coordinate domain is additionally checked by its
     * caller. These are deliberately tighter than the public codec. */
    boolean finiteCaveNoise(){
        if(mode!=Mode.STACK||smeared||parametersRange==null
                ||!Float.isFinite(parametersRange.min())||!Float.isFinite(parametersRange.max())
                ||!Float.isFinite(range.min())||!Float.isFinite(range.max())
                ||Math.abs(range.min())>1e6f||Math.abs(range.max())>1e6f)return false;
        for(var l:layers)if(!Double.isFinite(l.frequency)||l.frequency<=0||l.frequency>1.0
                ||!Float.isFinite(l.amplitude)||l.fudge!=0.0)return false;
        return true;
    }

    static boolean nativeVolumeEligible(Volume v){
        return v.width<=16&&v.height<=384&&v.depth<=16
                &&(long)v.x+(v.width-1L)*v.stepX<=Integer.MAX_VALUE
                &&(long)v.y+(v.height-1L)*v.stepY<=Integer.MAX_VALUE
                &&(long)v.z+(v.depth-1L)*v.stepZ<=Integer.MAX_VALUE;
    }

    /** Actual native stack volume order, including untouched masked
     * lanes and binary32 accumulation in original octave order. */
    void addNativeVolume(Volume v,double xz,double ys,float amplitude,float[] out,byte[] mask,NoiseLattice.VolumeScratch scratch){
        if(!nativeVolumeEligible(v)||out.length<v.size()||mask!=null&&mask.length<v.size()||mode==Mode.SIMPLEX)
            throw new IllegalArgumentException("outside native bounded Perlin volume");
        if(mode!=Mode.STACK)direct.addVolume(v,xz,ys,amplitude,smeared,fudge,out,mask,scratch);
        else for(Layer layer:layers)layer.lattice.addVolume(v,xz*layer.frequency,ys*layer.frequency,
                amplitude*layer.amplitude,smeared,layer.fudge,out,mask,scratch);
    }

    /** Probe order X/Z/Y, each layer accumulated sequentially in binary32. */
    public float[] volume(Volume v,double xzScale,double yScale,float amplitude) {
        float[] result=new float[v.size()];
        int i=0;
        for (int x=0; x<v.width; x++) for (int z=0; z<v.depth; z++) for (int y=0; y<v.height; y++) {
            int bx=v.x+x*v.stepX, by=v.y+y*v.stepY, bz=v.z+z*v.stepZ;
            if (mode==Mode.SIMPLEX) result[i] += amplitude*direct.simplex(bx*xzScale,by*yScale,bz*xzScale);
            else if(mode!=Mode.STACK) result[i] += amplitude*direct.perlin(bx*xzScale,by*yScale,bz*xzScale,smeared,fudge,true);
            else for (Layer l : layers)
                result[i] += (amplitude*l.amplitude)*l.lattice.perlin(bx*(xzScale*l.frequency),by*(yScale*l.frequency),
                        bz*(xzScale*l.frequency),smeared,l.fudge,true);
            i++;
        }
        return result;
    }
}
