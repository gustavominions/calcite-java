package calcite.runtime;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.lang.management.ManagementFactory;
import java.security.MessageDigest;
import java.util.*;

/** Existing staged membership owner, no durable compression/packet work in measurement. */
public final class StockTeamStageBulkProbe {
    private static final int MEMBERS=2048;
    private static volatile Tag sink;
    private static void eq(Object got,Object wanted){if(!Objects.equals(got,wanted))throw new AssertionError("values differ");}
    private static StockTeamBoard fixture(){
        var teams=new ArrayList<Tag>();
        for(int t=0;t<2;t++){
            var names=new ArrayList<Tag>();
            for(int i=t*MEMBERS;i<(t+1)*MEMBERS;i++)names.add(new StringTag("#m"+i));
            var f=new LinkedHashMap<String,Tag>();f.put("Name",new StringTag("t"+t));f.put("DisplayName",new StringTag("t"+t));f.put("Players",new ListTag(8,names));
            teams.add(new CompoundTag(f));
        }
        return StockTeamBoard.load(new ListTag(10,teams));
    }
    private static ListTag players(Tag board,String team){
        for(Tag raw:((ListTag)board).elements()){
            var row=(CompoundTag)raw;
            if(new StringTag(team).equals(row.children().get("Name")))return row.children().get("Players") instanceof ListTag n?n:new ListTag(0,List.of());
        }
        throw new AssertionError(team);
    }
    private static String hash(Tag value)throws Exception{
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(NbtCodec.writeNetwork(value)));
    }
    private static Tag transfer(StockTeamBoard base,List<String> names){
        var stage=new StockTeamBoard(base);
        for(String member:names){stage.removeMember("t0",member);stage.addMember("t1",member);}
        return stage.packed();
    }
    public static void main(String[] args)throws Exception{
        boolean candidate=args.length!=0;
        var base=fixture();Tag original=base.packed();var names=base.team("t0").members().names();
        // Mid-stage packed images, independent forks and a metadata
        // replacement must not alias a later exclusive member edit.
        var stage=new StockTeamBoard(base);stage.removeMember("t0",names.get(0));
        var firstMembers=stage.team("t0").members();Tag first=stage.packed();
        stage.removeMember("t0",names.get(1));
        if(candidate)eq(firstMembers==stage.team("t0").members(),true);
        eq(players(first,"t0").elements().size(),MEMBERS-1);
        eq(players(stage.packed(),"t0").elements().size(),MEMBERS-2);
        eq(players(original,"t0").elements().size(),MEMBERS);
        var fork=new StockTeamBoard(stage);
        stage.removeMember("t0",names.get(2));fork.removeMember("t0",names.get(3));
        var left=stage.packed();var right=fork.packed();
        eq(players(left,"t0").elements().contains(new StringTag(names.get(2))),false);
        eq(players(right,"t0").elements().contains(new StringTag(names.get(2))),true);
        eq(players(left,"t0").elements().contains(new StringTag(names.get(3))),true);
        eq(players(right,"t0").elements().contains(new StringTag(names.get(3))),false);
        var previous=stage.team("t0");var previousRow=previous.saved();
        stage.visual("t0","MemberNamePrefix",new StringTag("v"));
        stage.removeMember("t0",names.get(4));
        eq(players(stage.packed(),"t0").elements().size(),MEMBERS-4);
        eq(((ListTag)previousRow.children().get("Players")).elements().size(),MEMBERS-3);
        eq(previous.members().names().size(),MEMBERS-3);
        // Measure the actual staged membership operations. Final packing
        // included; packet encoding, file compression and I/O excluded.
        var bean=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
        bean.setThreadAllocatedMemoryEnabled(true);long tid=Thread.currentThread().threadId();
        sink=transfer(base,names);
        long start=bean.getThreadAllocatedBytes(tid);
        for(int i=0;i<3;i++)sink=transfer(base,names);
        long allocated=bean.getThreadAllocatedBytes(tid)-start;
        eq(players(sink,"t0").elements().size(),0);eq(players(sink,"t1").elements().size(),MEMBERS*2);
        eq(base.team("t0").members().names().size(),MEMBERS);eq(base.team("t1").members().names().size(),MEMBERS);
        String digest=hash(original)+" "+hash(first)+" "+hash(left)+" "+hash(right)+" "+hash(sink);
        eq(digest,"cd0bb9e40b5fcd8064bdc7f0eb38441c0def9c5a2fd3e4ea3a4d13f01a1b8500 "
                +"d116898213a8b9e4590f5ff80022924142bdc9124e8ca117aede549f18daf2b4 "
                +"03daa3625fae72288c425283f61d4c3df23b3af301b59a77153609d697ef015f "
                +"f018ef4abc63901d88324ee4460cda84868021612824e30a81c1ddd5795dc380 "
                +"500ef4d491197b00b5279ba3b653eeb9ad55e25f64d16d55660591b0567caeff");
        System.out.println("3 x 2048-member transfers (12288 staged membership ops) after one warmup, allocated "+allocated
                +" bytes; exact original/old/forks/final SHA256 "+digest);
    }
}
