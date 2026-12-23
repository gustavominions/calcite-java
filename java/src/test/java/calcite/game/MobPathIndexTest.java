package calcite.game;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Random;

public final class MobPathIndexTest {
    private static final String EXPECTED="0214d9403cd00f50ee001f1a30ded527f7aa7d024045b8928b49c4e8d80a23f9";
    public static void main(String[] args)throws Exception{
        var sha=MessageDigest.getInstance("SHA-256");
        var random=new Random(1605);
        int found=0;
        for(int i=0;i<800;i++){
            int x=random.nextInt(90)-45,z=random.nextInt(90)-45,y=random.nextInt(640)-320;
            var start=new BlockPos(x,y,z);
            var targets=new ArrayList<BlockPos>();
            for(int target=0;target<1+i%4;target++)targets.add(start.offset(random.nextInt(64)-32,random.nextInt(5)-2,random.nextInt(64)-32));
            if(i%9==0)targets.add(targets.getFirst());
            int salt=random.nextInt();
            boolean across=i%7==0;
            var limits=new MobPathSearch.Limits(12+i%31,i%4,12+i%230,1,across,i%3==0);
            var result=MobPathSearch.find(new MobPathSearch.Candidate(start,0,0),targets,p->neighbors(p,salt,start),limits);
            if(result.isPresent())found++;
            sha.update((i+":"+result+"\n").getBytes(StandardCharsets.UTF_8));
        }
        String hash=HexFormat.of().formatHex(sha.digest());
        if(!EXPECTED.equals(hash))throw new AssertionError("path hash "+hash);
        System.out.println("node index: "+found+"/800 nonempty path/debug results sha256 "+hash);
    }

    private static List<MobPathSearch.Candidate> neighbors(BlockPos p,int salt,BlockPos start){
        var out=new ArrayList<MobPathSearch.Candidate>();
        int word=(p.hashCode()^salt)*0x9e3779b9;
        int[][] offsets={{1,0,0},{-1,0,0},{0,0,1},{0,0,-1},{1,1,1},{-1,-1,-1},{0,1,0},{0,-1,0}};
        for(int i=0;i<offsets.length;i++){
            if(((word>>>i)&3)==0)continue;
            var at=offsets[i];var next=p.offset(at[0],at[1],at[2]);
            out.add(new MobPathSearch.Candidate(next,i%3,((word>>>(i+7))&3)*.2F));
        }
        // Deliberately provide two positions sharing the historical native int node hash.
        // The first admitted row must continue to win, even if the alternate has lower malus.
        if(p.equals(start)&&(salt&3)==0){
            out.add(new MobPathSearch.Candidate(start.offset(1,256,0),2,0.5F));
            out.add(new MobPathSearch.Candidate(start.offset(1,0,0),1,0F));
        }
        return out;
    }
}
