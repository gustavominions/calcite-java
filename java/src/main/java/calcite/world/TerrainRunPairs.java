package calcite.world;

import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Arrays;

/** Native rig.terrain.write_filled: primitive Y/Z/X runs over already
 * generated rows. The older Java perf branch used the same direct scan.
 * This owner neither changes nor exposes any terrain state array. */
final class TerrainRunPairs {
    private final int max;
    private int[] pairs;
    private int size;

    private TerrainRunPairs(int cells){
        max=Math.multiplyExact(cells,2);
        pairs=new int[Math.min(256,max)];
    }

    static TerrainRunPairs dense(int[] states,int length){
        var result=new TerrainRunPairs(length);
        int start=0;
        while(start<length){
            int id=states[start],end=start+1;
            while(end<length&&states[end]==id)end++;
            result.add(id,end-start);start=end;
        }
        return result;
    }

    /** A narrow retained body may omit only the canonical AIR suffix.
     * Preserve exact unsigned IDs and merge the tail into the last run. */
    static TerrainRunPairs narrow(char[] states,int used,int length){
        var result=new TerrainRunPairs(length);
        int start=0;
        while(start<used){
            int id=states[start],end=start+1;
            while(end<used&&states[end]==id)end++;
            result.add(id,end-start);start=end;
        }
        if(used<length)result.add(0,length-used);
        return result;
    }

    private void add(int id,int length){
        if(size!=0&&pairs[size-2]==id){pairs[size-1]+=length;return;}
        if(size==pairs.length)pairs=Arrays.copyOf(pairs,Math.min(max,Math.max(size+2,size*2)));
        pairs[size++]=id;pairs[size++]=length;
    }

    /** Same native big-endian count / pairs / two WG maps / marked
     * offsets. Write one owned byte image rather than one synchronized
     * DataOutputStream call per int. No change to the frame envelope. */
    void writeFilled(NoiseTerrain.Chunk chunk,DataOutputStream out)throws IOException{
        var level=chunk.level();int sections=level.height()/16,first=level.minY()>>4;
        int values=1+size+512+sections;
        for(int i=0;i<sections;i++)values=Math.addExact(values,chunk.fluidUpdates(first+i).size());
        byte[] bytes=new byte[Math.multiplyExact(values,4)];
        int at=put(bytes,0,size/2);
        for(int i=0;i<size;i++)at=put(bytes,at,pairs[i]);
        for(int z=0;z<16;z++)for(int x=0;x<16;x++)at=put(bytes,at,chunk.oceanFloor(x,z));
        for(int z=0;z<16;z++)for(int x=0;x<16;x++)at=put(bytes,at,chunk.worldSurface(x,z));
        for(int i=0;i<sections;i++){
            var marks=chunk.fluidUpdates(first+i);
            at=put(bytes,at,marks.size());
            for(int value:marks)at=put(bytes,at,value);
        }
        if(at!=bytes.length)throw new IllegalStateException("raw filled length differs");
        out.write(bytes);
    }
    private static int put(byte[] bytes,int at,int value){
        bytes[at]=(byte)(value>>>24);bytes[at+1]=(byte)(value>>>16);
        bytes[at+2]=(byte)(value>>>8);bytes[at+3]=(byte)value;return at+4;
    }
}
