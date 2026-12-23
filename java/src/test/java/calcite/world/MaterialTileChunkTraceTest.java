package calcite.world;

import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.util.HexFormat;

/** Compare complete ordinary blocks, both heightmaps, and ordered fluid update offsets. */
public final class MaterialTileChunkTraceTest {
    private record Case(String setting,long seed,int x,int z,int bottom,int height,int mode) {}
    private static final Case[] CASES={
        new Case("overworld",Long.MIN_VALUE,0,0,-64,384,0),
        new Case("amplified",Long.MIN_VALUE,0,0,-64,384,0),
        new Case("overworld",73,-5,7,-64,384,0),
        new Case("amplified",-4958278579644911341L,28,-73,-64,384,0),
        new Case("overworld",0,1874999,-1874999,-64,384,0),
        new Case("overworld",0,-9,12,-16,192,0),
        new Case("overworld",73,0,0,-64,384,1),
        new Case("amplified",73,0,0,-64,384,2),
        new Case("large_biomes",73,-3,4,-64,384,0),
        new Case("overworld",7691288805808601729L,29,-58,-64,384,0),
        new Case("overworld",7691288805808601729L,23,-58,-64,384,0),
    };
    private static final String[] HASHES={
        "610fe9b549b7d40f08dd485265b8688e5cc4aac580c726f34a0468084f701593",
        "e26cb4e3691bdfa08b3be272ae9468fcd06bdc59cf071f435f0322787f140029",
        "a5f5d43c285bc87d30837543a1f4aca7f678b5cf57b8a490abba03c29210c392",
        "e64679a419b43db1df6161318be938e7f06bc59ca80fc2089553bb058d7b22c9",
        "91e870041b626e37cc63121211c46ed70ad23b36c616890bef8614f1a03d4b2f",
        "fbb0b101f6b4182455c38778d38bd89d0989ab54d4d0158cf15893b0b0392e95",
        "dd09d24c9f40fb6eee3a60232704a035518c23df3d7451bb21d97f77d7cb804d",
        "1a673ac7f6078ec5cdfbf3dfb50e774c3dc1c43f841d462634dfc3fa07278acc",
        "5b730aa859c6166c42cf31d1193b55480bde22eede9a7447a331363a28d5164f",
        "443ff03eb5e4d7f97bc8e7589aa5134f67527cdf87a6a7ca979b0d95b7203ab0",
        "c1413f7b3d86d7c9ff494c2a6389ed3c516e0557b8d68eff0a8676409902b6f1",
    };
    private static final int[] MARKS={0, 0, 0, 0, 0, 0, 0, 0, 0, 60, 17};
    public static void main(String[] args)throws Exception{
        int caseIndex=0;
        for(Case c:CASES){
            var terrain=new NoiseTerrain(c.setting,c.seed);
            var level=new NoiseTerrain.Level(c.bottom,c.height);
            NoiseTerrain.DensityAdjustment adjustment=c.mode==1?(x,y,z)->((x&3)-(z&3))*0.005f:null;
            ClimateRouter.BlendAccess blend=c.mode==2?new ClimateRouter.BlendAccess(){
                public float alpha(int x,int z){return 1f;}
                public float offset(int x,int z){return 0f;}
                public float density(int x,int y,int z,float input){return input;}
            }:null;
            var chunk=terrain.chunk(c.x,c.z,level,adjustment,blend);
            var dig=MessageDigest.getInstance("SHA-256");var b=ByteBuffer.allocate(4);
            int marks=0;
            for(int y=c.bottom;y<c.bottom+c.height;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++)
                add(dig,b,chunk.state(x,y,z));
            for(int z=0;z<16;z++)for(int x=0;x<16;x++){add(dig,b,chunk.oceanFloor(x,z));add(dig,b,chunk.worldSurface(x,z));}
            for(int y=c.bottom>>4;y<(c.bottom+c.height)>>4;y++){
                var section=chunk.fluidUpdates(y);marks+=section.size();
                add(dig,b,section.size());for(int offset:section)add(dig,b,offset);
            }
            var hash=HexFormat.of().formatHex(dig.digest());
            if(!HASHES[caseIndex].equals(hash)||MARKS[caseIndex]!=marks)throw new AssertionError(c+" "+hash+" marks="+marks);
            caseIndex++;
            System.out.println(c+" "+hash+" marks="+marks);
        }
    }
    private static void add(MessageDigest d,ByteBuffer b,int n){b.putInt(0,n);d.update(b.array());}
}
