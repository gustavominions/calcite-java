package calcite.runtime;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.util.*;
import java.security.MessageDigest;
import java.lang.management.ManagementFactory;

public final class StockStorageLogicalSharingTest {
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static Tag wrap(Tag t){return new CompoundTag(Map.of("",t));}
    private static CompoundTag root(ListTag list){return new CompoundTag(Map.of("rows",list));}
    private static Tag logical(Tag raw){return raw instanceof CompoundTag c&&c.children().size()==1&&c.children().containsKey("")?c.children().get(""):raw;}
    private static ListTag rows(CompoundTag data){return (ListTag)data.children().get("rows");}
    private static CompoundTag fixture(int size){
        var raw=new ArrayList<Tag>(size);
        for(int i=0;i<size;i++){
            Tag value=switch(i&3){
                case 0->wrap(new IntTag(i));
                case 1->wrap(new StringTag("s"+i));
                case 2->{
                    var fields=new LinkedHashMap<String,Tag>();fields.put("id",new IntTag(i));
                    fields.put("nested",StockStoragePathTest.tag("[1,\"x\",3L]"));yield new CompoundTag(fields);
                }
                default->wrap(new CompoundTag(Map.of("",new IntTag(i))));
            };
            raw.add(value);
        }
        return root(new ListTag(10,raw));
    }
    private static CompoundTag edit(CompoundTag data,String path,String action,Tag value,int count){
        var changed=StockStoragePath.edit(data,path,action,value==null?List.of():List.of(value),0);
        eq(changed.count(),count);return (CompoundTag)changed.value();
    }
    private static void noncanonical(){
        var ordinary=(CompoundTag)StockStoragePathTest.tag("{a:1}");
        var data=root(new ListTag(10,List.of(wrap(ordinary),wrap(new IntTag(2)))));
        var edited=edit(data,"rows[1]","set",new IntTag(2),0);
        // A raw compound wrapper around an ordinary compound is
        // noncanonical. Prior Java/native logical encoding normalizes it.
        eq(rows(edited).elements().getFirst(),ordinary);
        data=root(new ListTag(10,List.of(wrap(new IntTag(1)),wrap(new IntTag(2)))));
        edited=edit(data,"rows[0]","set",new IntTag(1),0);
        eq(rows(edited),new ListTag(3,List.of(new IntTag(1),new IntTag(2))));
        // An equal logical compound with changed insertion order is NOT a
        // physically identical leaf. Preserve staged order of the new tag.
        var fields=new LinkedHashMap<String,Tag>();fields.put("a",new IntTag(1));fields.put("b",new IntTag(2));
        var first=new CompoundTag(fields);fields.clear();fields.put("b",new IntTag(2));fields.put("a",new IntTag(1));
        var reversed=new CompoundTag(fields);
        data=root(new ListTag(10,List.of(first)));
        edited=edit(data,"rows[0]","set",reversed,0);
        eq(List.copyOf(((CompoundTag)rows(edited).elements().getFirst()).children().keySet()),List.of("b","a"));
    }
    private static void large(boolean baseline)throws Exception{
        var data=fixture(4096);var original=data;var expected=new ArrayList<Tag>();
        for(var value:rows(data).elements())expected.add(logical(value));
        var digest=MessageDigest.getInstance("SHA-256");var random=new Random(1788);int checks=0;
        for(int i=0;i<4000;i++){
            int k=random.nextInt(expected.size());var selected=StockStoragePath.findRequired(data,"rows["+k+"]");
            eq(selected,List.of(expected.get(k)));eq(selected.getFirst()==expected.get(k),true);checks++;
        }
        eq(StockStoragePath.countQuery("rows[{nested:[1,\"x\"]}]").count(data),1024);
        eq(StockStoragePath.find(data,"rows[{nested:[1,\"x\"]}].nested[1]"),Collections.nCopies(1024,new StringTag("x")));
        eq(StockStoragePath.countQuery("rows[{nested:[\"x\",9]}]").count(data),0);
        for(int i=0;i<128;i++){
            int at=random.nextInt(expected.size());var old=rows(data);Tag value=new LongTag(i+100000L);
            data=edit(data,"rows["+at+"]","set",value,1);expected.set(at,value);
            var next=rows(data);
            if(!baseline)for(int j=0;j<old.elements().size();j++)if(j!=at)eq(old.elements().get(j)==next.elements().get(j),true);
            eq(StockStoragePath.findRequired(data,"rows["+at+"]").getFirst(),value);
            var noop=edit(data,"rows["+at+"]","set",new LongTag(i+100000L),0);
            if(!baseline)eq(noop==data,true);
            digest.update(NbtCodec.writeNamed(new Named("",data)));checks+=2;
        }
        eq(StockStoragePath.find(data,"rows[]"),expected);
        eq(rows(original).elements().size(),4096);
        // Existing canonical compound branches are reused on an equal
        // merge and rejected mutable decimal parent remains absent.
        var a=(CompoundTag)StockStoragePathTest.tag("{outer:{inner:{a:1,b:2}}}");
        var same=edit(a,"outer.inner","merge",StockStoragePathTest.tag("{b:2}"),0);
        if(!baseline)eq(same==a,true);
        try{StockStoragePath.edit(a,"outer.missing[0].child","set",List.of(new IntTag(7)),0);throw new AssertionError();}
        catch(StockStoragePath.Failure wanted){eq(wanted.key,"arguments.nbtpath.nothing_found");}
        eq(StockStoragePath.find(a,"outer.missing"),List.of());
        System.out.println(checks+" indexed mixed-list reads/edits, 1024 exact nested matches, noncanonical/order controls; physical digest "+HexFormat.of().formatHex(digest.digest()));
    }
    static volatile Object sink;
    private static void allocation(){
        var data=fixture(32768);String index="rows[16000]";Tag value=new IntTag(16000);
        var bean=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
        if(!bean.isThreadAllocatedMemorySupported())throw new IllegalStateException("thread allocation accounting unavailable");
        bean.setThreadAllocatedMemoryEnabled(true);long thread=Thread.currentThread().threadId();
        for(int i=0;i<20;i++){
            sink=StockStoragePath.find(data,index);
            sink=StockStoragePath.edit(data,index,"set",List.of(value),0);
        }
        long before=bean.getThreadAllocatedBytes(thread);
        for(int i=0;i<40;i++){
            sink=StockStoragePath.find(data,index);
            sink=StockStoragePath.edit(data,index,"set",List.of(value),0);
        }
        System.out.println("40 mixed-list indexed read/no-op pairs allocated "+(bean.getThreadAllocatedBytes(thread)-before)+" bytes");
    }
    public static void main(String[] args)throws Exception{
        if(args.length>0&&args[0].equals("allocation")){allocation();return;}
        noncanonical();large(args.length>0&&args[0].equals("baseline"));
    }
}
