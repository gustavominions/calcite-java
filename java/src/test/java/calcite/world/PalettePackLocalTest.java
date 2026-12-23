package calcite.world;
import java.util.*;
public final class PalettePackLocalTest {
    static RuntimePalette make(RuntimePalette.Kind kind,int n,int profile){
        int entries=kind.entries(), registry=120000;
        int[] keys=new int[n];for(int i=0;i<n;i++)keys[i]=70000+i;
        if(profile==1&&n>2){keys[0]=keys[n-1];keys[n/2]=keys[1];}
        if(profile==2)Arrays.fill(keys,90000);
        var r=new Random(n*139L+profile);
        int bits=Math.max(kind.minBits,32-Integer.numberOfLeadingZeros(n-1));
        var data=new BitStorage(bits,entries);
        for(int i=0;i<entries;i++)data.set(i,profile==3?r.nextInt(Math.max(1,n/2)):r.nextInt(n));
        var p=RuntimePalette.unpack(kind,registry,new RuntimePalette.DiskData(keys,data.words()));
        if(profile==4)for(int i=0;i<entries/8;i++)p.set(r.nextInt(entries),110000+r.nextInt(8));
        return p;
    }
    static RuntimePalette.DiskData scalar(RuntimePalette p){
        var map=new LinkedHashMap<Integer,Integer>();var remap=new int[p.entries()];
        for(int i=0;i<remap.length;i++){int value=p.get(i);remap[i]=map.computeIfAbsent(value,v->map.size());}
        int[] keys=map.keySet().stream().mapToInt(Integer::intValue).toArray();
        if(keys.length==1)return new RuntimePalette.DiskData(keys,null);
        int bits=Math.max(p.kind().minBits,32-Integer.numberOfLeadingZeros(keys.length-1));
        var data=new BitStorage(bits,remap.length);for(int i=0;i<remap.length;i++)data.set(i,remap[i]);
        return new RuntimePalette.DiskData(keys,data.words());
    }
    public static void main(String[] args){
        int cases=0;
        for(var kind:RuntimePalette.Kind.values())for(int n:new int[]{2,3,4,8,9,17,128,256,257})
            for(int profile=0;profile<5;profile++){
                if(n>kind.entries())continue;
                var p=make(kind,n,profile);var wire=p.wire();var expected=scalar(p);var actual=p.pack();
                if(!Arrays.equals(expected.palette(),actual.palette())||!Arrays.equals(expected.data(),actual.data())||!Arrays.equals(wire,p.wire()))
                    throw new AssertionError("palette order/data/wire "+kind+" "+n+" "+profile);
                var reopened=RuntimePalette.unpack(kind,p.registrySize(),actual);
                for(int i=0;i<p.entries();i++)if(p.get(i)!=reopened.get(i))throw new AssertionError("reopen");
                cases++;
            }
        System.out.println(cases+" exact local/global/stale/duplicate palette cases and unchanged wire bytes");
    }
}
