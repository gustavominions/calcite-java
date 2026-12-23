package calcite.world;

import java.util.function.IntFunction;

/** Exact 26.4.1 stock cave subtree, shared by amplified, large biomes and overworld.
 * Only the decoded stock-table hash and the unblended VOLUME owner admit this kernel.
 * Keep the graph's float operations, zero-multiply short-circuit, and selected branches. */
final class StockCaveDensity {
    private static final DensityGradient ENTRANCE_Y=DensityGradient.resolved(1,0,-10,30,.3f,0f);
    private static final DensityGradient ELEVATION_Y=DensityGradient.resolved(1,0,-64,320,8f,-40f);
    private final TerrainNoise entrance,roughMod,rough,rarity,spaghetti1,spaghetti2,thickness3,
            layer,cheese,modulator,spaghetti,thickness2,elevation,pillar,pillarRarity,pillarThickness;

    StockCaveDensity(IntFunction<TerrainNoise> noise) {
        entrance=noise.apply(7);roughMod=noise.apply(8);rough=noise.apply(9);
        rarity=noise.apply(10);spaghetti1=noise.apply(11);spaghetti2=noise.apply(12);thickness3=noise.apply(13);
        layer=noise.apply(14);cheese=noise.apply(15);modulator=noise.apply(16);spaghetti=noise.apply(17);
        thickness2=noise.apply(18);elevation=noise.apply(19);pillar=noise.apply(20);
        pillarRarity=noise.apply(21);pillarThickness=noise.apply(22);
    }

    float sample(float terrain,int x,int y,int z) {
        boolean shallow=DensitySelector.inRange(terrain,-1_000_000f,1.5625f);
        float cheeseLayer=shallow?0f:cheeseLayer(terrain,x,y,z);
        float entranceValue=(entrance.volumePoint(x,y,z,.75,.5,1f)+.37f)+ENTRANCE_Y.sample(x,y,z);
        float roughness=roughness(x,y,z);
        float caveEntrance=Math.min(entranceValue,roughness+spaghetti3d(x,y,z));
        if(shallow)return Math.min(terrain,mul(caveEntrance,5f));
        float cave=Math.min(cheeseLayer,caveEntrance);
        cave=Math.min(cave,spaghetti2d(x,y,z)+roughness);
        return Math.max(cave,pillar(x,y,z));
    }

    private float roughness(int x,int y,int z) {
        float amplitude=mul(roughMod.volumePoint(x,y,z,1,1,1f),-.05f)+-.05f;
        return amplitude==0f?0f:amplitude*(Math.abs(rough.volumePoint(x,y,z,1,1,1f))+-.4f);
    }

    private float spaghetti3d(int x,int y,int z) {
        float selector=rarity.volumePoint(x,y,z,2,1,1f);
        double scale;float amplitude;
        if(selector<-.5f){scale=1.3333333333333333;amplitude=.75f;}
        else if(selector<0f){scale=1;amplitude=1f;}
        else if(selector<.5f){scale=.6666666666666666;amplitude=1.5f;}
        else {scale=.5;amplitude=2f;}
        float a=Math.abs(mul(spaghetti1.volumePoint(x,y,z,scale,scale,1f),amplitude));
        float b=Math.abs(mul(spaghetti2.volumePoint(x,y,z,scale,scale,1f),amplitude));
        float thickness=mul(thickness3.volumePoint(x,y,z,1,1,1f),-.011500001f)+-.0765f;
        return Math.clamp(Math.max(a,b)+thickness,-1f,1f);
    }

    private float cheeseLayer(float terrain,int x,int y,int z) {
        float n=layer.volumePoint(x,y,z,1,8,1f);
        float layers=mul(n*n,4f);
        float value=Math.clamp(cheese.volumePoint(x,y,z,1,.6666666666666666,1f)+.27f,-1f,1f);
        return layers+(value+Math.clamp(mul(terrain,-.64f)+1.5f,0f,.5f));
    }

    private float spaghetti2d(int x,int y,int z) {
        float selector=modulator.volumePoint(x,y,z,2,1,1f);
        double scale;float amplitude;
        if(selector<-.75f){scale=2;amplitude=.5f;}
        else if(selector<-.5f){scale=1.3333333333333333;amplitude=.75f;}
        else if(selector<.5f){scale=1;amplitude=1f;}
        else if(selector<.75f){scale=.5;amplitude=2f;}
        else {scale=.3333333333333333;amplitude=3f;}
        float value=Math.abs(mul(spaghetti.volumePoint(x,y,z,scale,scale,1f),amplitude));
        float thickness=mul(thickness2.volumePoint(x,y,z,2,1,1f),-.34999996f)+-.95f;
        float a=value+mul(thickness,.083f);
        float b=Math.abs(mul(elevation.volumePoint(x,y,z,1,0,1f),8f)+ELEVATION_Y.sample(x,y,z))+thickness;
        return Math.clamp(Math.max(a,b*b*b),-1f,1f);
    }

    private float pillar(int x,int y,int z) {
        float first=mul(pillar.volumePoint(x,y,z,25,.3,1f),2f)
                +(mul(pillarRarity.volumePoint(x,y,z,1,1,1f),-1f)+-1f);
        float value=0f;
        if(first!=0f) {
            float n=mul(pillarThickness.volumePoint(x,y,z,1,1,1f),.55f)+.55f;
            value=first*(n*n*n);
        }
        return DensitySelector.inRange(value,-1_000_000f,.03f)?-1_000_000f:value;
    }

    private static float mul(float a,float b){return a==0f?0f:a*b;}
}
