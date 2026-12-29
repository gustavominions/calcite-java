package calcite.world;

import java.security.MessageDigest;
import java.util.HexFormat;

/** The native twelve-cell uniform/dry proof on actual seeded stock cells.
 * The transcript was captured before the dense bank and band shortcut. */
public final class NativeAquiferBandsTest {
    private static final int AIR=SurfaceAssets.state("minecraft:air"),WATER=SurfaceAssets.state("minecraft:water"),
            LAVA=SurfaceAssets.state("minecraft:lava"),SOLID=SurfaceAssets.state("minecraft:stone");
    private static long queries,marks,uniform,mixed,dry;
    private static TerrainAquifer make(long seed,boolean legacy,int bx,int bz,ClimateRouter.BlendAccess blend) {
        return new TerrainAquifer(new TerrainDensity("overworld",seed,legacy),seed,63,AIR,WATER,LAVA,SOLID,
                bx,-64,bz,bx+15,319,bz+15,blend);
    }
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static void write(TerrainAquifer a,int x,int y,int z,float density,MessageDigest digest) {
        int state=a.substance(x,y,z,density);
        digest.update((byte)(state>>>24));digest.update((byte)(state>>>16));digest.update((byte)(state>>>8));
        digest.update((byte)state);digest.update((byte)(a.marksFluid()?1:0));
        queries++;if(a.marksFluid())marks++;
    }
    private static void cuts(long seed,boolean legacy,int cx,int cz,ClimateRouter.BlendAccess blend,MessageDigest digest){
        int bx=cx*16,bz=cz*16;
        // Traverse columns in native downward order, then a disjoint
        // permutation that revisits bands, including the lava guard.
        var aq=make(seed,legacy,bx,bz,blend);
        for(int x=0;x<16;x++)for(int z=0;z<16;z++)for(int y=319;y>=-64;y--)
            write(aq,bx+x,y,bz+z,(x+z+y)%13==0?.125f:-Math.floorMod(x^z^y,11)*.03125f,digest);
        for(int i=0;i<24576;i++){
            int x=(i*131)&15,z=(i*17/3)&15,y=-55+(i%32);
            write(aq,bx+x,y,bz+z,-Math.floorMod(i,9)*.125f,digest);
        }

        // Count actual source statuses satisfying each native proof,
        // separately from the untouched owner above.
        if(blend!=null)return;
        var probe=make(seed,legacy,bx,bz,null);
        for(int gx=cx-1;gx<=cx;gx++)for(int gz=cz-1;gz<=cz;gz++)for(int gy=-5;gy<=26;gy++){
            TerrainAquifer.Status first=null;boolean same=true;int max=Integer.MIN_VALUE;
            for(int dx=0;dx<2;dx++)for(int dy=-1;dy<2;dy++)for(int dz=0;dz<2;dz++){
                var s=probe.gridStatus(gx+dx,gy+dy,gz+dz);
                if(first==null)first=s;else if(!first.equals(s))same=false;
                max=Math.max(max,s.level());
            }
            if(same)uniform++;else {mixed++;if(gy*12+10>=max+5)dry++;}
        }
    }
    public static void main(String[] args)throws Exception {
        var digest=MessageDigest.getInstance("SHA-256");
        for(long seed:new long[]{0,42,7691288805808601729L})for(boolean legacy:new boolean[]{false,true})
            cuts(seed,legacy,seed>42?1256:-3,seed>42?1257:5,null,digest);
        cuts(42,false,-3,5,new ClimateRouter.BlendAccess(){
            public float alpha(int x,int z){return .75f;}
            public float offset(int x,int z){return .05f;}
            public float density(int x,int y,int z,float input){return input+.025f;}
        },digest);
        String got=HexFormat.of().formatHex(digest.digest());
        System.out.printf("native aquifer bands: %d queries, %d marks, %d uniform, %d mixed, %d dry-bound bands; %s%n",
                queries,marks,uniform,mixed,dry,got);
        check(uniform>0&&mixed>0&&dry>0&&marks>0,"missing real proof witness");
        check(got.equals("f3cf867d15f9affa48d4bb46b1582d5e5cf3fe7f3e1dc46c46ae3e7eaf5fd972"),got);
    }
}
