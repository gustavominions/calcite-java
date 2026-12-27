package calcite.runtime;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.lang.management.ManagementFactory;
import java.security.MessageDigest;
import java.util.*;

/** Measure only the existing staged team-to-NBT projection, not compression or I/O. */
public final class StockTeamPackedProjectionProbe {
    private static volatile Tag sink;
    private static final int TEAM_SIZE=8192;
    private static CompoundTag team(String name,int start,int count,boolean opaque){
        var fields=new LinkedHashMap<String,Tag>();fields.put("Name",new StringTag(name));fields.put("DisplayName",new StringTag(name));
        var players=new ArrayList<Tag>();for(int i=start;i<start+count;i++)players.add(new StringTag("#member"+i));
        fields.put("Players",new ListTag(8,players));if(opaque)fields.put("CollisionRule",new StringTag("never"));
        return new CompoundTag(fields);
    }
    private static CompoundTag team(Tag packed,String name){
        for(Tag row:((ListTag)packed).elements())if(new StringTag(name).equals(((CompoundTag)row).children().get("Name")))return (CompoundTag)row;
        throw new AssertionError(name);
    }
    private static ListTag players(CompoundTag row){return (ListTag)row.children().get("Players");}
    private static void eq(Object got,Object want){if(!Objects.equals(got,want))throw new AssertionError(got+" != "+want);}
    private static String sha(byte[] data)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));}
    public static void main(String[] args)throws Exception{
        boolean candidate=args.length!=0;
        var input=new ArrayList<Tag>();
        for(int i=0;i<4;i++)input.add(team("t"+i,i*TEAM_SIZE,TEAM_SIZE,false));
        var opaque=team("opaque",4*TEAM_SIZE,1,true);input.add(opaque);
        var base=StockTeamBoard.load(new ListTag(10,input));
        Tag first=base.packed();var stage=new StockTeamBoard(base);
        stage.visual("t1","MemberNamePrefix",new StringTag("first"));
        Tag visual=stage.packed();
        for(int i=0;i<4;i++){
            var a=team(first,"t"+i);var b=team(visual,"t"+i);
            eq(players(a),players(b));
            if(candidate){
                eq(players(a)==players(b),true);
                eq(a==b,i!=1);
            }
        }
        eq(team(first,"opaque")==opaque,true);eq(team(visual,"opaque")==opaque,true);
        var moved=new StockTeamBoard(stage);String holder="#member"+TEAM_SIZE;
        moved.removeMember("t1",holder);moved.addMember("t2",holder);
        Tag movedImage=moved.packed();
        eq(players(team(visual,"t1")).elements().size(),TEAM_SIZE);
        eq(players(team(movedImage,"t1")).elements().size(),TEAM_SIZE-1);
        eq(players(team(movedImage,"t2")).elements().size(),TEAM_SIZE+1);
        eq(players(team(movedImage,"t1")).elements().contains(new StringTag(holder)),false);
        eq(players(team(movedImage,"t2")).elements().contains(new StringTag(holder)),true);
        if(candidate){
            eq(team(visual,"t0")==team(movedImage,"t0"),true);eq(team(visual,"t3")==team(movedImage,"t3"),true);
            eq(players(team(visual,"t1"))==players(team(movedImage,"t1")),false);
            eq(players(team(visual,"t2"))==players(team(movedImage,"t2")),false);
            eq(stage.packed().equals(visual),true);
        }
        base=moved;
        var mx=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
        if(!mx.isThreadAllocatedMemorySupported())throw new IllegalStateException("allocation unavailable");
        mx.setThreadAllocatedMemoryEnabled(true);long tid=Thread.currentThread().threadId();
        for(int i=0;i<20;i++){
            var next=new StockTeamBoard(base);next.visual("t1","MemberNamePrefix",new StringTag("warm"+i));sink=next.packed();base=next;
        }
        long start=mx.getThreadAllocatedBytes(tid);
        for(int i=0;i<40;i++){
            var next=new StockTeamBoard(base);next.visual("t1","MemberNamePrefix",new StringTag("edit"+i));sink=next.packed();base=next;
        }
        long allocation=mx.getThreadAllocatedBytes(tid)-start;
        // Encode only after the allocation measurement. The initial source,
        // old cut and final projected bytes all remain deterministic.
        String digest=sha(NbtCodec.writeNetwork(first))+" "+sha(NbtCodec.writeNetwork(visual))+" "
                +sha(NbtCodec.writeNetwork(movedImage))+" "+sha(NbtCodec.writeNetwork(sink));
        eq(digest,"cebc0c65635d6ba0ef5d44df67b27dde24bad148c8a2750e56bde3067f5fa701 "
                +"46ce0f99ee28724f60c4fa695c404b0709c946eafe4f1cc4d3447955f3e637e1 "
                +"97d941b55fbe919f8bc404bfd1b1cc3488a37e6ea3043efcdd4965b6cd1c8e71 "
                +"5fecf41e3899986b853715bef25f3e3dadbb427d1812fd88e78a6eb85a7d5232");
        System.out.println("32768 mutable members +1 refused policy row, 40 metadata projections after 20 warmups, allocated "+allocation
                +" bytes; exact NBT SHA256 "+digest);
    }
}
