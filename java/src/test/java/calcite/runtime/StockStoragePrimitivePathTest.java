package calcite.runtime;

import calcite.wire.NbtCodec.*;
import java.util.*;
import java.security.MessageDigest;
import java.nio.ByteBuffer;

/** Native numeric path operations independently evaluated as primitive values. */
public final class StockStoragePrimitivePathTest {
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static final int[] TYPES={7,11,12};
    private static Tag array(int type,List<Long> values){
        return switch(type){
            case 7->{var out=new byte[values.size()];for(int i=0;i<out.length;i++)out[i]=values.get(i).byteValue();yield new ByteArrayTag(out);}
            case 11->{var out=new int[values.size()];for(int i=0;i<out.length;i++)out[i]=values.get(i).intValue();yield new IntArrayTag(out);}
            case 12->{var out=new long[values.size()];for(int i=0;i<out.length;i++)out[i]=values.get(i);yield new LongArrayTag(out);}
            default->throw new AssertionError();
        };
    }
    private static Tag element(int type,long v){
        return switch(type){case 7->new ByteTag((byte)v);case 11->new IntTag((int)v);default->new LongTag(v);};
    }
    private static Long converted(int type,Tag tag){
        if(tag instanceof StringTag||tag instanceof CompoundTag||tag instanceof ListTag)return null;
        if(tag instanceof FloatTag f)return floating(type,f.value());
        if(tag instanceof DoubleTag d)return floating(type,d.value());
        long v=switch(tag){case ByteTag b->b.value();case ShortTag x->x.value();case IntTag x->x.value();case LongTag x->x.value();default->throw new AssertionError(tag);};
        return switch(type){case 7->(long)(byte)v;case 11->(long)(int)v;default->v;};
    }
    private static long floating(int type,double value){
        double v=Math.floor(value);
        return switch(type){case 7->(long)Math.min(127,Math.max(-128,(int)v));case 11->(long)(int)v;default->(long)v;};
    }
    private static Tag source(Random random,int type,List<Long> values){
        if(!values.isEmpty()&&random.nextInt(4)==0)return element(type,values.get(random.nextInt(values.size())));
        return switch(random.nextInt(10)){
            case 0->new ByteTag((byte)random.nextInt());
            case 1->new ShortTag((short)random.nextInt());
            case 2->new IntTag(random.nextInt());
            case 3->new LongTag(random.nextLong());
            case 4->new FloatTag(random.nextFloat()*1024-512);
            case 5->new DoubleTag(random.nextDouble()*1e20-5e19);
            case 6->new DoubleTag(Double.NaN);
            case 7->new DoubleTag(Double.POSITIVE_INFINITY);
            case 8->new StringTag("no");
            default->new CompoundTag(Map.of("x",new ByteTag((byte)1)));
        };
    }
    private static int index(int raw,int size){
        long i=raw<0?(long)size+raw:raw;return i<0||i>=size?-1:(int)i;
    }
    private static void checkedDigest(MessageDigest digest,int count,List<Long> values,boolean failed){
        var b=ByteBuffer.allocate(9+values.size()*8);b.putInt(count).putInt(values.size()).put((byte)(failed?1:0));
        for(long v:values)b.putLong(v);digest.update(b.array());
    }
    public static void main(String[] args)throws Exception{
        boolean baseline=args.length>0&&args[0].equals("baseline");
        var random=new Random(1788);var digest=MessageDigest.getInstance("SHA-256");int checks=0;
        for(int type:TYPES){
            var expected=new ArrayList<Long>();
            for(int i=0;i<40;i++)expected.add((long)i);
            var data=new CompoundTag(Map.of("array",array(type,expected)));
            for(int turn=0;turn<2000;turn++){
                int choice=random.nextInt(6),raw=random.nextInt(expected.size()+8)-4;
                if(random.nextBoolean())raw=-raw;
                boolean all=choice==1||choice==3;
                Tag value=source(random,type,expected);
                List<Tag> sources=choice==4?List.of(value,source(random,type,expected),source(random,type,expected)):List.of(value);
                String action=switch(choice){case 0,1->"set";case 2,3->"remove";case 4->"insert";default->"append";};
                String path=choice>=4?"array":all?"array[]":"array["+raw+"]";
                var prior=new ArrayList<>(expected);int at=index(raw,expected.size()),count=0;boolean failed=false;
                if(choice==0||choice==1){
                    Long next=converted(type,value);
                    if(all&&expected.isEmpty()){count=1;if(next!=null)expected.add(next);}
                    else if(next!=null){
                        if(all){
                            for(int i=0;i<expected.size();i++)if(!element(type,expected.get(i)).equals(value))count++;
                            Collections.fill(expected,next);
                        }else if(at>=0&&!element(type,expected.get(at)).equals(value)){
                            count=1;expected.set(at,next);
                        }
                    }
                }else if(choice==2||choice==3){
                    if(all){count=expected.size();expected.clear();}
                    else if(at>=0){count=1;expected.remove(at);}
                }else{
                    var numbers=new ArrayList<Long>();
                    for(var v:sources){Long n=converted(type,v);if(n!=null)numbers.add(n);}
                    long i=choice==5?expected.size():raw<0?(long)expected.size()+raw+1:raw;
                    if(!numbers.isEmpty()){
                        if(i<0||i>expected.size())failed=true;
                        else{expected.addAll((int)i,numbers);count=1;}
                    }
                }
                Tag before=data.children().get("array");
                try{
                    var changed=StockStoragePath.edit(data,path,action,sources,raw);
                    if(failed)throw new AssertionError("invalid insertion accepted");
                    eq(changed.count(),count);
                    var next=(CompoundTag)changed.value();eq(next.children().get("array"),array(type,expected));
                    if(!baseline&&prior.equals(expected))eq(next.children().get("array")==before,true);
                    data=next;
                }catch(StockStoragePath.Failure bad){
                    if(!failed)throw new AssertionError(bad.key);
                    eq(bad.key,"commands.data.modify.invalid_index");eq(expected,prior);
                }
                var find=StockStoragePath.find(data,"array[-1]");
                eq(find,expected.isEmpty()?List.of():List.of(element(type,expected.getLast())));
                eq(StockStoragePath.countQuery("array[]").count(data),expected.size());
                eq(StockStoragePath.find(data,"array[].missing"),List.of());
                if(!expected.isEmpty()){
                    try{StockStoragePath.findRequired(data,"array[].missing");throw new AssertionError();}
                    catch(StockStoragePath.Failure e){eq(e.path,"array[].missing");}
                }
                checkedDigest(digest,count,expected,failed);checks++;
            }
        }
        // Large indexed/all/insert operations: the result's old array stays
        // retained on typed equal results and nonnumeric no-op.
        int n=65_536;var large=new int[n];for(int i=0;i<n;i++)large[i]=i;
        var old=new IntArrayTag(large);var root=new CompoundTag(Map.of("array",old));
        var index=StockStoragePath.edit(root,"array[-1]","set",List.of(new LongTag(n-1)),0);
        eq(index.count(),1);
        eq(((CompoundTag)index.value()).children().get("array"),old);
        if(!baseline)eq(((CompoundTag)index.value()).children().get("array")==old,true);
        eq(StockStoragePath.find(root,"array[-1]"),List.of(new IntTag(n-1)));
        eq(StockStoragePath.countQuery("array[]").count(root),n);
        var set=StockStoragePath.edit(root,"array[]","set",List.of(new IntTag(7)),0);
        eq(set.count(),n-1);
        var changed=(IntArrayTag)((CompoundTag)set.value()).children().get("array");
        for(int v:changed.value())eq(v,7);
        eq(old.value()[0],0);
        var insert=StockStoragePath.edit(root,"array","insert",List.of(new StringTag("skip"),new IntTag(77),new LongTag(88)),-2);
        var inserted=(IntArrayTag)((CompoundTag)insert.value()).children().get("array");
        eq(insert.count(),1);eq(inserted.value().length,n+2);
        int[] v=inserted.value();eq(v[n-2],n-2);eq(v[n-1],77);eq(v[n],88);eq(v[n+1],n-1);
        for(String action:List.of("merge","insert")){
            try{StockStoragePath.edit(root,"array[]",action,List.of(new CompoundTag(Map.of("x",new IntTag(1)))),0);throw new AssertionError();}
            catch(StockStoragePath.Failure failed){eq(failed.key,"commands.data.modify.expected_"+(action.equals("merge")?"object":"list"));eq(failed.value,new IntTag(0));}
        }
        System.out.println(checks+" source-transcribed primitive path operations, 65536-element indexed/bulk controls; digest "+HexFormat.of().formatHex(digest.digest()));
    }
}
