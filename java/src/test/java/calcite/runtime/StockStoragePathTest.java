package calcite.runtime;
import calcite.wire.NbtCodec.*;
import calcite.world.CommandSnbtPrefix;
import java.util.List;

/** Exact native CommandStorage.change outcomes in the ordinary path subset. */
public final class StockStoragePathTest {
    public static Tag tag(String text){
        var parsed=CommandSnbtPrefix.read(text,0).orElseThrow();
        if(parsed.translation()!=null||parsed.end()!=text.length()||parsed.value()==null)
            throw new AssertionError("fixture SNBT: "+text);
        return parsed.value();
    }
    public static final String SRC="{nums:[1,2,3],comp:[{a:1,x:{m:1}},{b:2,x:{n:3}}],longs:[L;4294967297L,-4294967297L],text:\"bad\"}";
    public static final String DST="{bytes:[B;1b,2b],ints:[I;7,8],longs:[L;9L],empty:[],scalar:1}";
    public record Case(String label,String command,String path,String action,int index,
                       String from,String value,String status,String after) {
        public String feedback(){
            if(status.equals("0"))return "commands.data.merge.failed";
            return Character.isDigit(status.charAt(0))?"commands.data.storage.modified":status;
        }
    }
    public static final List<Case> CASES=List.of(
            new Case("append-missing","data modify storage fixture:dst list append from storage fixture:src nums[]","list","append",0,"fixture:src","nums[]","1","{bytes:[B;1B,2B],empty:[],ints:[I;7,8],list:[1,2,3],longs:[L;9L],scalar:1}"),
            new Case("prepend-all","data modify storage fixture:dst list prepend from storage fixture:src nums[]","list","prepend",0,"fixture:src","nums[]","1","{bytes:[B;1B,2B],empty:[],ints:[I;7,8],list:[1,2,3,1,2,3],longs:[L;9L],scalar:1}"),
            new Case("insert-negative","data modify storage fixture:dst list insert -2 from storage fixture:src nums[]","list","insert",-2,"fixture:src","nums[]","1","{bytes:[B;1B,2B],empty:[],ints:[I;7,8],list:[1,2,3,1,2,1,2,3,3],longs:[L;9L],scalar:1}"),
            new Case("merge-all","data modify storage fixture:dst combined merge from storage fixture:src comp[]","combined","merge",0,"fixture:src","comp[]","1","{bytes:[B;1B,2B],combined:{a:1,b:2,x:{m:1,n:3}},empty:[],ints:[I;7,8],list:[1,2,3,1,2,1,2,3,3],longs:[L;9L],scalar:1}"),
            new Case("set-last","data modify storage fixture:dst picked set from storage fixture:src nums[]","picked","set",0,"fixture:src","nums[]","1","{bytes:[B;1B,2B],combined:{a:1,b:2,x:{m:1,n:3}},empty:[],ints:[I;7,8],list:[1,2,3,1,2,1,2,3,3],longs:[L;9L],picked:3,scalar:1}"),
            new Case("create-list-child","data modify storage fixture:dst created[].n set value 7","created[].n","set",0,null,"7","1","{bytes:[B;1B,2B],combined:{a:1,b:2,x:{m:1,n:3}},created:[{n:7}],empty:[],ints:[I;7,8],list:[1,2,3,1,2,1,2,3,3],longs:[L;9L],picked:3,scalar:1}"),
            new Case("replace-all-compounds","data modify storage fixture:dst created[] set value {n:8}","created[]","set",0,null,"{n:8}","1","{bytes:[B;1B,2B],combined:{a:1,b:2,x:{m:1,n:3}},created:[{n:8}],empty:[],ints:[I;7,8],list:[1,2,3,1,2,1,2,3,3],longs:[L;9L],picked:3,scalar:1}"),
            new Case("set-empty-list","data modify storage fixture:dst empty[] set value 9","empty[]","set",0,null,"9","1","{bytes:[B;1B,2B],combined:{a:1,b:2,x:{m:1,n:3}},created:[{n:8}],empty:[9],ints:[I;7,8],list:[1,2,3,1,2,1,2,3,3],longs:[L;9L],picked:3,scalar:1}"),
            new Case("set-negative-index","data modify storage fixture:dst list[-1] set value 11","list[-1]","set",0,null,"11","1","{bytes:[B;1B,2B],combined:{a:1,b:2,x:{m:1,n:3}},created:[{n:8}],empty:[9],ints:[I;7,8],list:[1,2,3,1,2,1,2,3,11],longs:[L;9L],picked:3,scalar:1}"),
            new Case("set-all-list","data modify storage fixture:dst list[] set value 5","list[]","set",0,null,"5","9","{bytes:[B;1B,2B],combined:{a:1,b:2,x:{m:1,n:3}},created:[{n:8}],empty:[9],ints:[I;7,8],list:[5,5,5,5,5,5,5,5,5],longs:[L;9L],picked:3,scalar:1}"),
            new Case("remove-negative-index","data remove storage fixture:dst list[-1]","list[-1]","remove",0,null,null,"1","{bytes:[B;1B,2B],combined:{a:1,b:2,x:{m:1,n:3}},created:[{n:8}],empty:[9],ints:[I;7,8],list:[5,5,5,5,5,5,5,5],longs:[L;9L],picked:3,scalar:1}"),
            new Case("append-self-snapshot","data modify storage fixture:dst list append from storage fixture:dst list[]","list","append",0,"fixture:dst","list[]","1","{bytes:[B;1B,2B],combined:{a:1,b:2,x:{m:1,n:3}},created:[{n:8}],empty:[9],ints:[I;7,8],list:[5,5,5,5,5,5,5,5,5,5,5,5,5,5,5,5],longs:[L;9L],picked:3,scalar:1}"),
            new Case("byte-equivalent-cast","data modify storage fixture:dst bytes[0] set value 257","bytes[0]","set",0,null,"257","1","{bytes:[B;1B,2B],combined:{a:1,b:2,x:{m:1,n:3}},created:[{n:8}],empty:[9],ints:[I;7,8],list:[5,5,5,5,5,5,5,5,5,5,5,5,5,5,5,5],longs:[L;9L],picked:3,scalar:1}"),
            new Case("byte-floor","data modify storage fixture:dst bytes[-1] set value -3.2d","bytes[-1]","set",0,null,"-3.2d","1","{bytes:[B;1B,-4B],combined:{a:1,b:2,x:{m:1,n:3}},created:[{n:8}],empty:[9],ints:[I;7,8],list:[5,5,5,5,5,5,5,5,5,5,5,5,5,5,5,5],longs:[L;9L],picked:3,scalar:1}"),
            new Case("byte-all","data modify storage fixture:dst bytes[] set value 300","bytes[]","set",0,null,"300","2","{bytes:[B;44B,44B],combined:{a:1,b:2,x:{m:1,n:3}},created:[{n:8}],empty:[9],ints:[I;7,8],list:[5,5,5,5,5,5,5,5,5,5,5,5,5,5,5,5],longs:[L;9L],picked:3,scalar:1}"),
            new Case("byte-append-sources","data modify storage fixture:dst bytes append from storage fixture:src nums[]","bytes","append",0,"fixture:src","nums[]","1","{bytes:[B;44B,44B,1B,2B,3B],combined:{a:1,b:2,x:{m:1,n:3}},created:[{n:8}],empty:[9],ints:[I;7,8],list:[5,5,5,5,5,5,5,5,5,5,5,5,5,5,5,5],longs:[L;9L],picked:3,scalar:1}"),
            new Case("byte-prepend","data modify storage fixture:dst bytes prepend value 128","bytes","prepend",0,null,"128","1","{bytes:[B;-128B,44B,44B,1B,2B,3B],combined:{a:1,b:2,x:{m:1,n:3}},created:[{n:8}],empty:[9],ints:[I;7,8],list:[5,5,5,5,5,5,5,5,5,5,5,5,5,5,5,5],longs:[L;9L],picked:3,scalar:1}"),
            new Case("byte-insert-negative","data modify storage fixture:dst bytes insert -2 value 3.9f","bytes","insert",-2,null,"3.9f","1","{bytes:[B;-128B,44B,44B,1B,2B,3B,3B],combined:{a:1,b:2,x:{m:1,n:3}},created:[{n:8}],empty:[9],ints:[I;7,8],list:[5,5,5,5,5,5,5,5,5,5,5,5,5,5,5,5],longs:[L;9L],picked:3,scalar:1}"),
            new Case("byte-remove-index","data remove storage fixture:dst bytes[1]","bytes[1]","remove",0,null,null,"1","{bytes:[B;-128B,44B,1B,2B,3B,3B],combined:{a:1,b:2,x:{m:1,n:3}},created:[{n:8}],empty:[9],ints:[I;7,8],list:[5,5,5,5,5,5,5,5,5,5,5,5,5,5,5,5],longs:[L;9L],picked:3,scalar:1}"),
            new Case("byte-remove-all","data remove storage fixture:dst bytes[]","bytes[]","remove",0,null,null,"6","{bytes:[B;],combined:{a:1,b:2,x:{m:1,n:3}},created:[{n:8}],empty:[9],ints:[I;7,8],list:[5,5,5,5,5,5,5,5,5,5,5,5,5,5,5,5],longs:[L;9L],picked:3,scalar:1}"),
            new Case("byte-empty-set","data modify storage fixture:dst bytes[] set value -999d","bytes[]","set",0,null,"-999d","1","{bytes:[B;-128B],combined:{a:1,b:2,x:{m:1,n:3}},created:[{n:8}],empty:[9],ints:[I;7,8],list:[5,5,5,5,5,5,5,5,5,5,5,5,5,5,5,5],longs:[L;9L],picked:3,scalar:1}"),
            new Case("int-wrap-sources","data modify storage fixture:dst ints append from storage fixture:src longs[]","ints","append",0,"fixture:src","longs[]","1","{bytes:[B;-128B],combined:{a:1,b:2,x:{m:1,n:3}},created:[{n:8}],empty:[9],ints:[I;7,8,1,-1],list:[5,5,5,5,5,5,5,5,5,5,5,5,5,5,5,5],longs:[L;9L],picked:3,scalar:1}"),
            new Case("int-floor-clamp","data modify storage fixture:dst ints[0] set value 2147483649d","ints[0]","set",0,null,"2147483649d","1","{bytes:[B;-128B],combined:{a:1,b:2,x:{m:1,n:3}},created:[{n:8}],empty:[9],ints:[I;2147483647,8,1,-1],list:[5,5,5,5,5,5,5,5,5,5,5,5,5,5,5,5],longs:[L;9L],picked:3,scalar:1}"),
            new Case("int-remove-negative","data remove storage fixture:dst ints[-1]","ints[-1]","remove",0,null,null,"1","{bytes:[B;-128B],combined:{a:1,b:2,x:{m:1,n:3}},created:[{n:8}],empty:[9],ints:[I;2147483647,8,1],list:[5,5,5,5,5,5,5,5,5,5,5,5,5,5,5,5],longs:[L;9L],picked:3,scalar:1}"),
            new Case("long-append-sources","data modify storage fixture:dst longs append from storage fixture:src nums[]","longs","append",0,"fixture:src","nums[]","1","{bytes:[B;-128B],combined:{a:1,b:2,x:{m:1,n:3}},created:[{n:8}],empty:[9],ints:[I;2147483647,8,1],list:[5,5,5,5,5,5,5,5,5,5,5,5,5,5,5,5],longs:[L;9L,1L,2L,3L],picked:3,scalar:1}"),
            new Case("long-floor","data modify storage fixture:dst longs[-1] set value 4.5d","longs[-1]","set",0,null,"4.5d","1","{bytes:[B;-128B],combined:{a:1,b:2,x:{m:1,n:3}},created:[{n:8}],empty:[9],ints:[I;2147483647,8,1],list:[5,5,5,5,5,5,5,5,5,5,5,5,5,5,5,5],longs:[L;9L,1L,2L,4L],picked:3,scalar:1}"),
            new Case("long-all-floor","data modify storage fixture:dst longs[] set value -3.1d","longs[]","set",0,null,"-3.1d","4","{bytes:[B;-128B],combined:{a:1,b:2,x:{m:1,n:3}},created:[{n:8}],empty:[9],ints:[I;2147483647,8,1],list:[5,5,5,5,5,5,5,5,5,5,5,5,5,5,5,5],longs:[L;-4L,-4L,-4L,-4L],picked:3,scalar:1}"),
            new Case("long-insert","data modify storage fixture:dst longs insert 1 value 4294967297L","longs","insert",1,null,"4294967297L","1","{bytes:[B;-128B],combined:{a:1,b:2,x:{m:1,n:3}},created:[{n:8}],empty:[9],ints:[I;2147483647,8,1],list:[5,5,5,5,5,5,5,5,5,5,5,5,5,5,5,5],longs:[L;-4L,4294967297L,-4L,-4L,-4L],picked:3,scalar:1}"),
            new Case("array-ignore-text","data modify storage fixture:dst ints insert 999 from storage fixture:src text","ints","insert",999,"fixture:src","text","0","{bytes:[B;-128B],combined:{a:1,b:2,x:{m:1,n:3}},created:[{n:8}],empty:[9],ints:[I;2147483647,8,1],list:[5,5,5,5,5,5,5,5,5,5,5,5,5,5,5,5],longs:[L;-4L,4294967297L,-4L,-4L,-4L],picked:3,scalar:1}"),
            new Case("invalid-index","data modify storage fixture:dst list insert 999 value 2","list","insert",999,null,"2","commands.data.modify.invalid_index","{bytes:[B;-128B],combined:{a:1,b:2,x:{m:1,n:3}},created:[{n:8}],empty:[9],ints:[I;2147483647,8,1],list:[5,5,5,5,5,5,5,5,5,5,5,5,5,5,5,5],longs:[L;-4L,4294967297L,-4L,-4L,-4L],picked:3,scalar:1}"),
            new Case("expected-list","data modify storage fixture:dst scalar append value 2","scalar","append",0,null,"2","commands.data.modify.expected_list","{bytes:[B;-128B],combined:{a:1,b:2,x:{m:1,n:3}},created:[{n:8}],empty:[9],ints:[I;2147483647,8,1],list:[5,5,5,5,5,5,5,5,5,5,5,5,5,5,5,5],longs:[L;-4L,4294967297L,-4L,-4L,-4L],picked:3,scalar:1}"),
            new Case("expected-object","data modify storage fixture:dst scalar merge value {a:1}","scalar","merge",0,null,"{a:1}","commands.data.modify.expected_object","{bytes:[B;-128B],combined:{a:1,b:2,x:{m:1,n:3}},created:[{n:8}],empty:[9],ints:[I;2147483647,8,1],list:[5,5,5,5,5,5,5,5,5,5,5,5,5,5,5,5],longs:[L;-4L,4294967297L,-4L,-4L,-4L],picked:3,scalar:1}"),
            new Case("remove-missing","data remove storage fixture:dst absent","absent","remove",0,null,null,"0","{bytes:[B;-128B],combined:{a:1,b:2,x:{m:1,n:3}},created:[{n:8}],empty:[9],ints:[I;2147483647,8,1],list:[5,5,5,5,5,5,5,5,5,5,5,5,5,5,5,5],longs:[L;-4L,4294967297L,-4L,-4L,-4L],picked:3,scalar:1}"),
            new Case("set-unchanged","data modify storage fixture:dst scalar set value 1","scalar","set",0,null,"1","0","{bytes:[B;-128B],combined:{a:1,b:2,x:{m:1,n:3}},created:[{n:8}],empty:[9],ints:[I;2147483647,8,1],list:[5,5,5,5,5,5,5,5,5,5,5,5,5,5,5,5],longs:[L;-4L,4294967297L,-4L,-4L,-4L],picked:3,scalar:1}")
    );
    private static void checkFound(CompoundTag data,String path,String expected) {
        if(!StockStoragePath.find(data,path).equals(((ListTag)tag(expected)).elements()))
            throw new AssertionError("found "+path);
    }
    public static void main(String[] args) {
        var src=(CompoundTag)tag(SRC);var dst=(CompoundTag)tag(DST);
        for(var row:CASES) {
            var values=row.action().equals("remove")?List.<Tag>of():
                    row.from()==null?List.of(tag(row.value())):
                    StockStoragePath.find(row.from().equals("fixture:src")?src:dst,row.value());
            try{
                var result=StockStoragePath.edit(dst,row.path(),row.action(),values,row.index());
                if(!Integer.toString(result.count()).equals(row.status()))
                    throw new AssertionError(row.label()+" count "+result.count()+" != "+row.status());
                if(result.count()!=0)dst=(CompoundTag)result.value();
            }catch(StockStoragePath.Failure failure){
                if(!failure.key.equals(row.status()))throw new AssertionError(row.label()+" "+failure.key,failure);
            }
            if(!dst.equals(tag(row.after())))throw new AssertionError(row.label()+" value "+CommandSnbtPrefix.print(dst));
        }
        checkFound(dst,"bytes[0]","[-128b]");
        checkFound(dst,"ints[]","[2147483647,8,1]");
        checkFound(dst,"longs[-1]","[-4L]");
        checkFound(dst,"created[].n","[8]");
        checkFound(dst,"list[-1]","[5]");
        System.out.println("34 native storage edit counts/errors/values and 5 path reads exact");
    }
}
