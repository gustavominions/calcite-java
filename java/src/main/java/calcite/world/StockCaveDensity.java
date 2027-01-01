package calcite.world;

import java.util.function.IntFunction;

/** The native stock cave DAG under the verified five-grid corner owner.
 * Preserve every f32 operation and the original selected branches.
 * No terrain saturation, approximate bounds or noise-cell memo is used. */
final class StockCaveDensity {
    private static final DensityGradient ENTRANCE_Y=DensityGradient.resolved(1,0,-10,30,.3f,0f);
    private static final DensityGradient ELEVATION_Y=DensityGradient.resolved(1,0,-64,320,8f,-40f);
    private final TerrainNoise entrance,roughMod,rough,rarity,spaghetti1,spaghetti2,thickness3,
            layer,cheese,modulator,spaghetti,thickness2,pillar,pillarRarity,pillarThickness;

    @FunctionalInterface interface Elevation {float sample(int x,int y,int z);}

    StockCaveDensity(IntFunction<TerrainNoise> noise) {
        entrance=noise.apply(7);roughMod=noise.apply(8);rough=noise.apply(9);
        rarity=noise.apply(10);spaghetti1=noise.apply(11);spaghetti2=noise.apply(12);thickness3=noise.apply(13);
        layer=noise.apply(14);cheese=noise.apply(15);modulator=noise.apply(16);spaghetti=noise.apply(17);
        thickness2=noise.apply(18);pillar=noise.apply(20);
        pillarRarity=noise.apply(21);pillarThickness=noise.apply(22);
    }

    float sample(float terrain,int x,int y,int z,Elevation elevation) {
        boolean shallow=DensitySelector.inRange(terrain,-1_000_000f,1.5625f);
        float cheeseLayer=shallow?0f:cheeseLayer(terrain,x,y,z);
        float entranceValue=(noiseAt(entrance,x,y,z,.75,.5)+.37f)+ENTRANCE_Y.sample(x,y,z);
        float roughness=roughness(x,y,z);
        float spaghetti3d=Math.clamp(spaghettiMaximum(x,y,z)+thickness3d(x,y,z),-1f,1f);
        float caveEntrance=Math.min(entranceValue,roughness+spaghetti3d);
        if(shallow)return Math.min(terrain,mul(caveEntrance,5f));
        float cave=Math.min(cheeseLayer,caveEntrance);
        cave=Math.min(cave,spaghetti2d(x,y,z,elevation)+roughness);
        return Math.max(cave,pillar(x,y,z));
    }

    private static final boolean NATIVE_VOLUME=Boolean.parseBoolean(System.getProperty("calcite.referenceNativeCaveVolume","true"));
    static boolean nativeVolumeEnabled(){return NATIVE_VOLUME;}
    // Separate opt-in; the previously measured masked volume default and
    // every scalar, foreign or unproved source stay unchanged.
    private static final boolean SHALLOW_MIN=Boolean.getBoolean("calcite.referenceStockShallowMin");
    static boolean shallowMinEnabled(){return SHALLOW_MIN;}
    record ShallowCounts(int active,int shallow,int omitted){}


    /** One bounded scratch owner per early corner cut context. Native
     * masked sampler nodes fill their active lanes over the exact volume;
     * no noise outputs survive into another cut. */
    static final class VolumeScratch {
        private static final int LIMIT=5*49*5;
        final float[] terrain=new float[LIMIT],cheeseValues=new float[LIMIT],roughValues=new float[LIMIT],
                entranceValues=new float[LIMIT],work=new float[LIMIT],other=new float[LIMIT],branch=new float[LIMIT],
                first=new float[LIMIT],output=new float[LIMIT];
        final float[] bottomAlpha=new float[49],topAlpha=new float[49];
        final byte[] active=new byte[LIMIT],deep=new byte[LIMIT],selected=new byte[LIMIT],choices=new byte[LIMIT];
        final NoiseLattice.VolumeScratch noise=new NoiseLattice.VolumeScratch(true);
        float[] boundThickness;
        byte[] boundNeeded;
        int boundActive,boundShallow,boundOmitted;
        ShallowCounts shallowCounts(){return new ShallowCounts(boundActive,boundShallow,boundOmitted);}
        void prepareBound(){
            if(boundNeeded==null){boundThickness=new float[LIMIT];boundNeeded=new byte[LIMIT];}
        }
    }

    // Exact native Select thresholds, one branch scale per live lane.
    private static final float[] THREE_LIMITS={-.5f,0f,.5f},TWO_LIMITS={-.75f,-.5f,.5f,.75f};
    private static final double[] THREE_SCALE={1.3333333333333333,1,.6666666666666666,.5},
            TWO_SCALE={2,1.3333333333333333,1,.5,.3333333333333333};
    private static final float[] THREE_GAIN={.75f,1f,1.5f,2f},TWO_GAIN={.5f,.75f,1f,2f,3f};

    private static void clear(float[] out,int n){java.util.Arrays.fill(out,0,n,0f);}
    private static boolean any(byte[] mask,int n){for(int i=0;i<n;i++)if(mask[i]!=0)return true;return false;}
    private static void noiseVolume(TerrainNoise noise,TerrainNoise.Volume v,double xz,double ys,float[] out,byte[] mask,VolumeScratch s){
        clear(out,v.size());
        if(any(mask,v.size()))noise.addNativeVolume(v,xz,ys,1f,out,mask,s.noise);
    }
    private static void select(TerrainNoise firstNoise,TerrainNoise secondNoise,TerrainNoise.Volume v,byte[] active,
                               float[] selector,float[] limits,double[] scales,float[] gain,float[] result,VolumeScratch s){
        int n=v.size();
        for(int i=0;i<n;i++)if(active[i]!=0)s.choices[i]=(byte)DensitySelector.intervalIndex(selector[i],limits);
        clear(result,n);
        for(int k=0;k<scales.length;k++){
            boolean live=false;
            for(int i=0;i<n;i++){boolean selected=active[i]!=0&&s.choices[i]==k;s.selected[i]=(byte)(selected?1:0);live|=selected;}
            if(!live)continue;
            // Gain is applied AFTER each independent noise stack.
            // Moving it into octave amplitude changes f32 accumulation.
            noiseVolume(firstNoise,v,scales[k],scales[k],s.other,s.selected,s);
            if(secondNoise!=null)noiseVolume(secondNoise,v,scales[k],scales[k],s.branch,s.selected,s);
            for(int i=0;i<n;i++)if(s.selected[i]!=0){
                float a=Math.abs(mul(s.other[i],gain[k]));
                result[i]=secondNoise==null?a:Math.max(a,Math.abs(mul(s.branch[i],gain[k])));
            }
        }
    }

    /** Native Choice/Select/Noise volume execution over just the active
     * stock corner lanes. The original shallow/deep/rarity/zero masks
     * remain authoritative; caller-owned inactive output is untouched. */
    void fill(TerrainNoise.Volume v,float[] terrain,byte[] active,float[] out,Elevation elevation,VolumeScratch s){
        fill(v,terrain,active,out,elevation,s,false);
    }

    /** Only the decoded stock graph/ordinary native corner caller may
     * pass authenticatedBound. The finite layer and coordinate proof is
     * rechecked before any new lane is omitted. */
    void fill(TerrainNoise.Volume v,float[] terrain,byte[] active,float[] out,Elevation elevation,VolumeScratch s,
              boolean authenticatedBound){
        int n=v.size();
        if(!TerrainNoise.nativeVolumeEligible(v)||v.width()>5||v.depth()>5||v.height()>49
                ||terrain.length<n||active.length<n||out.length<n||out==terrain)
            throw new IllegalArgumentException("outside bounded stock cave volume");
        s.boundActive=s.boundShallow=s.boundOmitted=0;
        boolean bound=authenticatedBound&&spaghetti1.finiteCaveNoise()&&spaghetti2.finiteCaveNoise()
                &&v.x()>=-30_000_000&&v.z()>=-30_000_000&&v.y()>=-64
                &&(long)v.x()+(v.width()-1L)*v.stepX()<=30_000_000
                &&(long)v.z()+(v.depth()-1L)*v.stepZ()<=30_000_000
                &&(long)v.y()+(v.height()-1L)*v.stepY()<=320;
        boolean deep=false,live=false;
        for(int i=0;i<n;i++){
            boolean enabled=active[i]!=0,d=enabled&&!DensitySelector.inRange(terrain[i],-1_000_000f,1.5625f);
            s.deep[i]=(byte)(d?1:0);deep|=d;live|=enabled;
        }
        if(!live)return;
        // The first branch owns the two expensive cheese sources only
        // on deep lanes, before the shared entrances and roughness.
        if(deep){
            noiseVolume(layer,v,1,8,s.work,s.deep,s);
            noiseVolume(cheese,v,1,.6666666666666666,s.other,s.deep,s);
            for(int i=0;i<n;i++)if(s.deep[i]!=0){
                float a=s.work[i],layers=mul(a*a,4f);
                float b=Math.clamp(s.other[i]+.27f,-1f,1f);
                s.cheeseValues[i]=layers+(b+Math.clamp(mul(terrain[i],-.64f)+1.5f,0f,.5f));
            }
        }
        noiseVolume(entrance,v,.75,.5,s.entranceValues,active,s);
        int ny=v.height();
        for(int i=0;i<n;i++)if(active[i]!=0){int y=v.y()+(i%ny)*v.stepY();s.entranceValues[i]=(s.entranceValues[i]+.37f)+ENTRANCE_Y.sample(0,y,0);}

        noiseVolume(roughMod,v,1,1,s.roughValues,active,s);
        for(int i=0;i<n;i++){
            float a=active[i]!=0?mul(s.roughValues[i],-.05f)+-.05f:0f;
            s.roughValues[i]=a;s.selected[i]=(byte)(active[i]!=0&&a!=0f?1:0);
        }
        noiseVolume(rough,v,1,1,s.work,s.selected,s);
        for(int i=0;i<n;i++)if(active[i]!=0)s.roughValues[i]=s.selected[i]==0?0f:s.roughValues[i]*(Math.abs(s.work[i])+-.4f);

        byte[] needed=active;
        if(bound){
            s.prepareBound();
            needed=s.boundNeeded;
            // Import only the perf branch's strict finite min proof into
            // the new native masked-volume owner. No saturation, LastCells
            // or changed arithmetic: thickness is now an independently
            // sampled lower-bound operand (same exact f32 operation).
            noiseVolume(thickness3,v,1,1,s.boundThickness,active,s);
            for(int i=0;i<n;i++){
                if(active[i]==0){needed[i]=0;continue;}
                s.boundActive++;
                float thickness=mul(s.boundThickness[i],-.011500001f)+-.0765f;
                s.boundThickness[i]=thickness;
                if(s.deep[i]==0){
                    s.boundShallow++;
                    // max(abs(spag1),abs(spag2)) is finite and >= 0;
                    // addition, clamp and multiplication by 5 are
                    // monotone. Keep strict inequality, including all
                    // zero/tie/NaN controls on the original route.
                    float known=Math.min(terrain[i],mul(s.entranceValues[i],5f));
                    float lower=mul(s.roughValues[i]+Math.clamp(thickness,-1f,1f),5f);
                    if(known!=0f&&lower!=0f&&Float.isFinite(known)&&Float.isFinite(lower)&&Float.isFinite(s.entranceValues[i])
                            &&Float.isFinite(s.roughValues[i])&&Float.isFinite(thickness)&&known<lower){
                        out[i]=known;needed[i]=0;s.boundOmitted++;continue;
                    }
                }
                needed[i]=1;
            }
            if(s.boundActive==s.boundOmitted)return;
        }
        noiseVolume(rarity,v,2,1,s.work,needed,s);
        select(spaghetti1,spaghetti2,v,needed,s.work,THREE_LIMITS,THREE_SCALE,THREE_GAIN,s.first,s);
        if(!bound)noiseVolume(thickness3,v,1,1,s.work,active,s);
        for(int i=0;i<n;i++)if(needed[i]!=0){
            float thickness=bound?s.boundThickness[i]:mul(s.work[i],-.011500001f)+-.0765f;
            float spaghetti3d=Math.clamp(s.first[i]+thickness,-1f,1f);
            float caveEntrance=Math.min(s.entranceValues[i],s.roughValues[i]+spaghetti3d);
            // Retain the selected branch's exact scalar operation order.
            out[i]=s.deep[i]==0?Math.min(terrain[i],mul(caveEntrance,5f)):Math.min(s.cheeseValues[i],caveEntrance);
        }
        if(!deep)return;

        noiseVolume(modulator,v,2,1,s.work,s.deep,s);
        select(spaghetti,null,v,s.deep,s.work,TWO_LIMITS,TWO_SCALE,TWO_GAIN,s.first,s);
        noiseVolume(thickness2,v,2,1,s.work,s.deep,s);
        int i=0;
        for(int x=0;x<v.width();x++)for(int z=0;z<v.depth();z++)for(int y=0;y<ny;y++,i++)if(s.deep[i]!=0){
            int bx=v.x()+x*v.stepX(),by=v.y()+y*v.stepY(),bz=v.z()+z*v.stepZ();
            float thickness=mul(s.work[i],-.34999996f)+-.95f;
            float a=s.first[i]+mul(thickness,.083f);
            float b=Math.abs(mul(elevation.sample(bx,by,bz),8f)+ELEVATION_Y.sample(bx,by,bz))+thickness;
            out[i]=Math.min(out[i],Math.clamp(Math.max(a,b*b*b),-1f,1f)+s.roughValues[i]);
        }

        noiseVolume(pillar,v,25,.3,s.work,s.deep,s);
        noiseVolume(pillarRarity,v,1,1,s.other,s.deep,s);
        for(i=0;i<n;i++){
            float a=s.deep[i]!=0?mul(s.work[i],2f)+(mul(s.other[i],-1f)+-1f):0f;
            s.first[i]=a;s.selected[i]=(byte)(s.deep[i]!=0&&a!=0f?1:0);
        }
        noiseVolume(pillarThickness,v,1,1,s.work,s.selected,s);
        for(i=0;i<n;i++)if(s.deep[i]!=0){
            float value=0f;
            if(s.selected[i]!=0){float a=mul(s.work[i],.55f)+.55f;value=s.first[i]*(a*a*a);}
            out[i]=Math.max(out[i],DensitySelector.inRange(value,-1_000_000f,.03f)?-1_000_000f:value);
        }
    }

    private float roughness(int x,int y,int z) {
        float amplitude=mul(noiseAt(roughMod,x,y,z,1,1),-.05f)+-.05f;
        return amplitude==0f?0f:amplitude*(Math.abs(noiseAt(rough,x,y,z,1,1))+-.4f);
    }

    private float spaghettiMaximum(int x,int y,int z) {
        float selector=noiseAt(rarity,x,y,z,2,1);
        double scale;float amplitude;
        if(selector<-.5f){scale=1.3333333333333333;amplitude=.75f;}
        else if(selector<0f){scale=1;amplitude=1f;}
        else if(selector<.5f){scale=.6666666666666666;amplitude=1.5f;}
        else {scale=.5;amplitude=2f;}
        float a=Math.abs(mul(noiseAt(spaghetti1,x,y,z,scale,scale),amplitude));
        float b=Math.abs(mul(noiseAt(spaghetti2,x,y,z,scale,scale),amplitude));
        return Math.max(a,b);
    }

    private float thickness3d(int x,int y,int z) {
        return mul(noiseAt(thickness3,x,y,z,1,1),-.011500001f)+-.0765f;
    }

    private float cheeseLayer(float terrain,int x,int y,int z) {
        float n=noiseAt(layer,x,y,z,1,8);
        float layers=mul(n*n,4f);
        float value=Math.clamp(noiseAt(cheese,x,y,z,1,.6666666666666666)+.27f,-1f,1f);
        return layers+(value+Math.clamp(mul(terrain,-.64f)+1.5f,0f,.5f));
    }

    private float spaghetti2d(int x,int y,int z,Elevation elevation) {
        float selector=noiseAt(modulator,x,y,z,2,1);
        double scale;float amplitude;
        if(selector<-.75f){scale=2;amplitude=.5f;}
        else if(selector<-.5f){scale=1.3333333333333333;amplitude=.75f;}
        else if(selector<.5f){scale=1;amplitude=1f;}
        else if(selector<.75f){scale=.5;amplitude=2f;}
        else {scale=.3333333333333333;amplitude=3f;}
        float value=Math.abs(mul(noiseAt(spaghetti,x,y,z,scale,scale),amplitude));
        float thickness=mul(noiseAt(thickness2,x,y,z,2,1),-.34999996f)+-.95f;
        float a=value+mul(thickness,.083f);
        float b=Math.abs(mul(elevation.sample(x,y,z),8f)+ELEVATION_Y.sample(x,y,z))+thickness;
        return Math.clamp(Math.max(a,b*b*b),-1f,1f);
    }

    private float pillar(int x,int y,int z) {
        float first=mul(noiseAt(pillar,x,y,z,25,.3),2f)
                +(mul(noiseAt(pillarRarity,x,y,z,1,1),-1f)+-1f);
        float value=0f;
        if(first!=0f) {
            float n=mul(noiseAt(pillarThickness,x,y,z,1,1),.55f)+.55f;
            value=first*(n*n*n);
        }
        return DensitySelector.inRange(value,-1_000_000f,.03f)?-1_000_000f:value;
    }

    private static float noiseAt(TerrainNoise noise,int x,int y,int z,double xz,double ys) {
        return noise.volumePoint(x,y,z,xz,ys,1f);
    }

    private static float mul(float a,float b){return a==0f?0f:a*b;}
}
