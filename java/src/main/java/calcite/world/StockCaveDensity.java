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
