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

    private final boolean stockBounds;

    StockCaveDensity(IntFunction<TerrainNoise> noise){this(noise,false);}

    StockCaveDensity(IntFunction<TerrainNoise> noise,boolean stockBounds) {
        this.stockBounds=stockBounds;
        entrance=noise.apply(7);roughMod=noise.apply(8);rough=noise.apply(9);
        rarity=noise.apply(10);spaghetti1=noise.apply(11);spaghetti2=noise.apply(12);thickness3=noise.apply(13);
        layer=noise.apply(14);cheese=noise.apply(15);modulator=noise.apply(16);spaghetti=noise.apply(17);
        thickness2=noise.apply(18);elevation=noise.apply(19);pillar=noise.apply(20);
        pillarRarity=noise.apply(21);pillarThickness=noise.apply(22);
    }

    /** Per-router, per-sampling-context layer scratch. Retain no sampled output. */
    static final class Scratch {
        private final StockCaveDensity owner;
        private final TerrainNoise.LastCells[] cells;
        private Scratch(StockCaveDensity owner) {
            this.owner=owner;
            cells=new TerrainNoise.LastCells[]{owner.entrance.newLastCells(),owner.roughMod.newLastCells(),owner.rough.newLastCells(),
                    owner.rarity.newLastCells(),owner.spaghetti1.newLastCells(),owner.spaghetti2.newLastCells(),owner.thickness3.newLastCells(),
                    owner.layer.newLastCells(),owner.cheese.newLastCells(),owner.modulator.newLastCells(),owner.spaghetti.newLastCells(),
                    owner.thickness2.newLastCells(),owner.elevation.newLastCells(),owner.pillar.newLastCells(),owner.pillarRarity.newLastCells(),
                    owner.pillarThickness.newLastCells()};
        }
        void clear(){for(var cell:cells)cell.clear();}
    }

    Scratch scratch(){return new Scratch(this);}

    float sample(float terrain,int x,int y,int z) {return sample(terrain,x,y,z,null);}

    float sample(float terrain,int x,int y,int z,Scratch scratch) {
        if(scratch!=null&&scratch.owner!=this)throw new IllegalArgumentException("cave scratch belongs to another router");
        boolean shallow=DensitySelector.inRange(terrain,-1_000_000f,1.5625f);
        float cheeseLayer=shallow?0f:cheeseLayer(terrain,x,y,z,scratch);
        float entranceValue=(noiseAt(entrance,0,scratch,x,y,z,.75,.5)+.37f)+ENTRANCE_Y.sample(x,y,z);
        float roughness=roughness(x,y,z,scratch);
        float spaghetti3d;
        if(shallow&&stockBounds) {
            // Native min/max static range: max(abs(a),abs(b)) >= 0. The
            // pinned ordinary two-lattice rarity/3D noises have finite
            // weights and frequencies -11/-7, so neither omitted arm can
            // hide a NaN at integer world coordinates. Float addition,
            // clamp and positive multiplication are monotone. Strictness
            // retains the original path on ties (including signed zero).
            float thickness=thickness3d(x,y,z,scratch);
            float known=Math.min(terrain,mul(entranceValue,5f));
            float lower=mul(roughness+Math.clamp(thickness,-1f,1f),5f);
            if(known<lower)return known;
            spaghetti3d=Math.clamp(spaghettiMaximum(x,y,z,scratch)+thickness,-1f,1f);
        } else {
            spaghetti3d=Math.clamp(spaghettiMaximum(x,y,z,scratch)+thickness3d(x,y,z,scratch),-1f,1f);
        }
        float caveEntrance=Math.min(entranceValue,roughness+spaghetti3d);
        if(shallow)return Math.min(terrain,mul(caveEntrance,5f));
        float cave=Math.min(cheeseLayer,caveEntrance);
        cave=Math.min(cave,spaghetti2d(x,y,z,scratch)+roughness);
        return Math.max(cave,pillar(x,y,z,scratch));
    }

    private float roughness(int x,int y,int z,Scratch scratch) {
        float amplitude=mul(noiseAt(roughMod,1,scratch,x,y,z,1,1),-.05f)+-.05f;
        return amplitude==0f?0f:amplitude*(Math.abs(noiseAt(rough,2,scratch,x,y,z,1,1))+-.4f);
    }

    private float spaghettiMaximum(int x,int y,int z,Scratch scratch) {
        float selector=noiseAt(rarity,3,scratch,x,y,z,2,1);
        double scale;float amplitude;
        if(selector<-.5f){scale=1.3333333333333333;amplitude=.75f;}
        else if(selector<0f){scale=1;amplitude=1f;}
        else if(selector<.5f){scale=.6666666666666666;amplitude=1.5f;}
        else {scale=.5;amplitude=2f;}
        float a=Math.abs(mul(noiseAt(spaghetti1,4,scratch,x,y,z,scale,scale),amplitude));
        float b=Math.abs(mul(noiseAt(spaghetti2,5,scratch,x,y,z,scale,scale),amplitude));
        return Math.max(a,b);
    }

    private float thickness3d(int x,int y,int z,Scratch scratch) {
        return mul(noiseAt(thickness3,6,scratch,x,y,z,1,1),-.011500001f)+-.0765f;
    }

    private float cheeseLayer(float terrain,int x,int y,int z,Scratch scratch) {
        float n=noiseAt(layer,7,scratch,x,y,z,1,8);
        float layers=mul(n*n,4f);
        float value=Math.clamp(noiseAt(cheese,8,scratch,x,y,z,1,.6666666666666666)+.27f,-1f,1f);
        return layers+(value+Math.clamp(mul(terrain,-.64f)+1.5f,0f,.5f));
    }

    private float spaghetti2d(int x,int y,int z,Scratch scratch) {
        float selector=noiseAt(modulator,9,scratch,x,y,z,2,1);
        double scale;float amplitude;
        if(selector<-.75f){scale=2;amplitude=.5f;}
        else if(selector<-.5f){scale=1.3333333333333333;amplitude=.75f;}
        else if(selector<.5f){scale=1;amplitude=1f;}
        else if(selector<.75f){scale=.5;amplitude=2f;}
        else {scale=.3333333333333333;amplitude=3f;}
        float value=Math.abs(mul(noiseAt(spaghetti,10,scratch,x,y,z,scale,scale),amplitude));
        float thickness=mul(noiseAt(thickness2,11,scratch,x,y,z,2,1),-.34999996f)+-.95f;
        float a=value+mul(thickness,.083f);
        float b=Math.abs(mul(noiseAt(elevation,12,scratch,x,y,z,1,0),8f)+ELEVATION_Y.sample(x,y,z))+thickness;
        return Math.clamp(Math.max(a,b*b*b),-1f,1f);
    }

    private float pillar(int x,int y,int z,Scratch scratch) {
        float first=mul(noiseAt(pillar,13,scratch,x,y,z,25,.3),2f)
                +(mul(noiseAt(pillarRarity,14,scratch,x,y,z,1,1),-1f)+-1f);
        float value=0f;
        if(first!=0f) {
            float n=mul(noiseAt(pillarThickness,15,scratch,x,y,z,1,1),.55f)+.55f;
            value=first*(n*n*n);
        }
        return DensitySelector.inRange(value,-1_000_000f,.03f)?-1_000_000f:value;
    }

    private static float noiseAt(TerrainNoise noise,int slot,Scratch scratch,int x,int y,int z,double xz,double ys) {
        return scratch==null?noise.volumePoint(x,y,z,xz,ys,1f)
                :noise.volumePointLastCells(x,y,z,xz,ys,1f,scratch.cells[slot]);
    }

    private static float mul(float a,float b){return a==0f?0f:a*b;}
}
