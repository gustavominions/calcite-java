package calcite.runtime;

import calcite.wire.NbtCodec.*;
import calcite.world.CommandSnbtPrefix;
import java.util.*;
import static calcite.runtime.StockStoragePathTest.tag;

/** Logical ListTag (native nbt/tag.calx read/unwrap/element_type/write and path.calx). */
public final class StockStorageMixedListTest {
    private static void eq(Object got,Object wanted){if(!Objects.equals(got,wanted))throw new AssertionError(got+" != "+wanted);}
    private static CompoundTag root(Tag list){return new CompoundTag(Map.of("list",list));}
    private static CompoundTag edit(CompoundTag root,String path,String action,List<Tag> values,int index,int count){
        var changed=StockStoragePath.edit(root,path,action,values,index);
        eq(changed.count(),count);return (CompoundTag)changed.value();
    }
    private static Tag item(CompoundTag root,String path){return StockStoragePath.findRequired(root,path).getFirst();}
    private static void printed(CompoundTag data,String expect){eq(CommandSnbtPrefix.print(data),expect);}

    private static void concrete(){
        var data=(CompoundTag)tag("{list:[1,\"text\",{id:1,v:2},[2,\"z\"],[I;3,4]]}");
        eq(item(data,"list[1]"),new StringTag("text"));
        eq(item(data,"list[{id:1}].v"),new IntTag(2));
        eq(item(data,"list[-2][1]"),new StringTag("z"));
        eq(item(data,"list[-1][0]"),new IntTag(3));
        data=edit(data,"list[0]","set",List.of(new StringTag("head")),0,1);
        data=edit(data,"list","append",List.of(new LongTag(8)),0,1);
        data=edit(data,"list","prepend",List.of(new ByteTag((byte)5)),0,1);
        data=edit(data,"list","insert",List.of(new ShortTag((short)7),tag("{id:2}")),-2,1);
        data=edit(data,"list[{id:1}]","merge",List.of(tag("{v:9}")),0,1);
        printed(data,"{list:[5b,\"head\",\"text\",{id:1,v:9},[2,\"z\"],[I;3,4],7s,{id:2},8L]}");
        data=edit(data,"list[{id:2}]","remove",List.of(),0,1);
        data=edit(data,"list[1]","remove",List.of(),0,1);
        eq(StockStoragePath.find(data,"list[]").size(),7);
        data=edit(data,"list[]","set",List.of(new StringTag("same")),0,7);
        var homogeneous=(ListTag)data.children().get("list");
        eq(homogeneous.elementType(),8);eq(homogeneous.elements(),Collections.nCopies(7,new StringTag("same")));
        edit(data,"list[]","set",List.of(new StringTag("same")),0,0);
    }

    private static void wrapperIdentity(){
        var literal=new CompoundTag(Map.of("",new IntTag(9)));
        var nested=new CompoundTag(Map.of("",literal));
        var data=root(new ListTag(10,List.of(nested)));
        eq(item(data,"list[0]"),literal);
        // It is a real logical compound, not two traversable wrapper levels.
        var normal=(CompoundTag)tag("{n:1}");
        data=edit(data,"list","append",List.of(normal),0,1);
        var physical=(ListTag)data.children().get("list");
        eq(physical.elements(),List.of(nested,normal));
        eq(StockStoragePath.find(data,"list[{}]"),List.of(literal,normal));
        data=edit(data,"list[-1]","remove",List.of(),0,1);
        eq(data.children().get("list"),new ListTag(10,List.of(nested)));
        var alternative=root(new ListTag(10,List.of(new CompoundTag(Map.of("",new IntTag(1))),
                new CompoundTag(Map.of("",new IntTag(2))))));
        eq(StockStoragePath.logicalEquals(alternative,tag("{list:[1,2]}")),true);
        edit(alternative,"list","set",List.of(tag("[1,2]")),0,0);
        edit(alternative,"list[0]","set",List.of(new IntTag(1)),0,0);
    }

    private static void churn(){
        var rand=new SplittableRandom(1788);
        var kinds=List.of(tag("1"),tag("7b"),tag("\"text\""),tag("{id:1}"),tag("[1,\"n\"]"),tag("[L;1L,2L]"));
        var data=root(new ListTag(0,List.of()));var mirror=new ArrayList<Tag>();
        for(int step=0;step<2000;step++){
            Tag value=kinds.get(rand.nextInt(kinds.size()));
            int op=mirror.isEmpty()?0:rand.nextInt(4);
            if(op==0){
                data=edit(data,"list","append",List.of(value),0,1);mirror.add(value);
            }else if(op==1){
                int at=rand.nextInt(mirror.size()+1);
                data=edit(data,"list","insert",List.of(value),at,1);mirror.add(at,value);
            }else if(op==2){
                int at=rand.nextInt(mirror.size());
                int count=Objects.equals(mirror.get(at),value)?0:1;
                data=edit(data,"list["+at+"]","set",List.of(value),0,count);mirror.set(at,value);
            }else{
                int at=rand.nextInt(mirror.size());
                data=edit(data,"list["+at+"]","remove",List.of(),0,1);mirror.remove(at);
            }
            eq(StockStoragePath.find(data,"list[]"),mirror);
            var dumped=CommandSnbtPrefix.print(data);
            eq(StockStoragePath.logicalEquals(data,tag(dumped)),true);
        }
        System.out.println("2000 mixed-list edits checked against independent retained logical sequence and SNBT round trip");
    }
    public static void main(String[]args){concrete();wrapperIdentity();churn();}
}
