package calcite.world;

import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.util.HexFormat;

public final class NoiseTerrainTest {
    public static void main(String[] args) throws Exception {
        // Exact expanded first chunk and both heightmaps of each original *-origin vector.
        check("caves",Long.MIN_VALUE,-64,384,"1407d020bbd700ea7c2712f0a9fe74917cfeb6400ad9d1cfb489addb7d6bd6f2");
        check("floating_islands",Long.MIN_VALUE,-64,384,"e743a821d793a1743a50bc7c26b02218c8cda31bd8945ce1e2d35382fc21d61a");
        check("nether",-4958278579644911341L,0,256,"e88e1f0a4257343f78e55a696c87d1db8dac5f40d10186dec3a4f61fbcd95696");
        check("end",Long.MIN_VALUE,0,256,"d01156dd6bae5bd5b44d3fd12aaceea56a20ba9c3e1537090c2ef747f2487528");

        NoiseTerrain nether=new NoiseTerrain("minecraft:nether",0L);
        var below=new NoiseTerrain.Level(-64,16);
        var disjoint=nether.column(89,-51,below);
        if (disjoint.height()!=0 || disjoint.minY()!=0 || disjoint.oceanFloor()!=0 || disjoint.worldSurface()!=0)
            throw new AssertionError("empty base column uses the clamped bottom");
        var empty=nether.chunk(0,0,below);
        if (empty.state(1,-56,2)!=0 || empty.oceanFloor(1,2)!=-64 || empty.worldSurface(1,2)!=-64)
            throw new AssertionError("empty chunk uses the level bottom");
        mustReject(()->new NoiseTerrain.Level(-64,Integer.MAX_VALUE));
        mustReject(()->new NoiseTerrain("example:untrusted",0L));
    }

    private static void check(String settings,long seed,int minY,int height,String expected) throws Exception {
        var model=new NoiseTerrain(settings,seed);
        var level=new NoiseTerrain.Level(minY,height);
        var live=model.chunk(0,0,level);
        var chunk=switch(settings) {
            case "nether","end" -> model.stoneChunk(0,0,level,null);
            default -> live;
        };
        int stone=id("stone"), material=id(switch(settings) {
            case "nether" -> "netherrack";
            case "end" -> "end_stone";
            default -> "stone";
        });
        var digest=MessageDigest.getInstance("SHA-256");
        var bytes=ByteBuffer.allocate(Integer.BYTES);
        for(int y=minY;y<minY+height;y++) for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
            int probe=chunk.state(x,y,z);
            if(live.state(x,y,z)!=(probe==stone?material:probe)) throw new AssertionError(settings+" live block");
            append(digest,bytes,probe);
        }
        for(int z=0;z<16;z++) for(int x=0;x<16;x++)
            if(live.oceanFloor(x,z)!=chunk.oceanFloor(x,z) || live.worldSurface(x,z)!=chunk.worldSurface(x,z))
                throw new AssertionError(settings+" live heightmap");
        for(int z=0;z<16;z++) for(int x=0;x<16;x++) append(digest,bytes,chunk.oceanFloor(x,z));
        for(int z=0;z<16;z++) for(int x=0;x<16;x++) append(digest,bytes,chunk.worldSurface(x,z));
        String got=HexFormat.of().formatHex(digest.digest());
        if (!expected.equals(got)) throw new AssertionError(settings+": "+got);
        var section=live.section((minY+64)>>4);
        for(int y=0;y<16;y++) for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
            if (section.get((y<<8)|(z<<4)|x)!=live.state(x,minY+64+y,z))
                throw new AssertionError("section palette is not vertical Y/Z/X data");
        }
    }

    private static int id(String name) {
        return VanillaWorldRegistries.v26_4_1().blockStates().decode(new calcite.wire.NbtCodec.StringTag("minecraft:"+name));
    }

    private static void append(MessageDigest digest,ByteBuffer bytes,int value) {
        bytes.putInt(0,value);
        digest.update(bytes.array());
    }

    private static void mustReject(Runnable invalid) {
        try { invalid.run(); }
        catch (IllegalArgumentException correct) { return; }
        throw new AssertionError("invalid input accepted");
    }
}
