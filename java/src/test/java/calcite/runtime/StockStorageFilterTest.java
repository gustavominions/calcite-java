package calcite.runtime;
import calcite.wire.NbtCodec.*;
import calcite.world.CommandSnbtPrefix;
import java.util.List;
import static calcite.runtime.StockStoragePathTest.tag;

/** Native CommandStorage.change and NbtPath.get fixture at 0a957126. */
public final class StockStorageFilterTest {
    public static final String SRC="{matches:[{k:1,n:6},{k:2,n:7},{k:1,n:8}],nums:[I;3,4]}";
    public static final String DST="{kind:\"root\",obj:{k:1,n:2,sub:{x:3}},rows:[{k:1,n:1,t:[1,2]},{k:2,n:2,t:[2,1]},{k:1,n:3,t:[]}],empty:[],ints:[I;1,2],emptyobj:{},bad:[{a:[]},{a:0}],\"a.b\":{k:1,n:3}}";
    public record Case(String label,String command,String path,String action,String value,String status,String after,String nativeAfter) {
        public String feedback(){
            return status.equals("0")?"commands.data.merge.failed":Character.isDigit(status.charAt(0))?
                    "commands.data.storage.modified":status.split(":",2)[0];
        }
    }
    public record Read(String path,String status) {}
    public static final List<Case> CASES=List.of(
            new Case("key-match-set","data modify storage fixture:dst obj{k:1}.n set value 5","obj{k:1}.n","set","5","1","{a.b:{k:1,n:3},bad:[{a:[]},{a:0}],empty:[],emptyobj:{},ints:[I;1,2],kind:\"root\",obj:{k:1,n:5,sub:{x:3}},rows:[{k:1,n:1,t:[1,2]},{k:2,n:2,t:[2,1]},{k:1,n:3,t:[]}]}",null),
            new Case("key-match-wrong-type","data modify storage fixture:dst obj{k:1b}.n set value 9","obj{k:1b}.n","set","9","arguments.nbtpath.nothing_found:obj{k:1b}","{a.b:{k:1,n:3},bad:[{a:[]},{a:0}],empty:[],emptyobj:{},ints:[I;1,2],kind:\"root\",obj:{k:1,n:5,sub:{x:3}},rows:[{k:1,n:1,t:[1,2]},{k:2,n:2,t:[2,1]},{k:1,n:3,t:[]}]}",null),
            new Case("key-create","data modify storage fixture:dst made{k:3}.v set value 7","made{k:3}.v","set","7","1","{a.b:{k:1,n:3},bad:[{a:[]},{a:0}],empty:[],emptyobj:{},ints:[I;1,2],kind:\"root\",made:{k:3,v:7},obj:{k:1,n:5,sub:{x:3}},rows:[{k:1,n:1,t:[1,2]},{k:2,n:2,t:[2,1]},{k:1,n:3,t:[]}]}",null),
            new Case("key-final-absent","data modify storage fixture:dst later{k:3} set value {k:3}","later{k:3}","set","{k:3}","0","{a.b:{k:1,n:3},bad:[{a:[]},{a:0}],empty:[],emptyobj:{},ints:[I;1,2],kind:\"root\",made:{k:3,v:7},obj:{k:1,n:5,sub:{x:3}},rows:[{k:1,n:1,t:[1,2]},{k:2,n:2,t:[2,1]},{k:1,n:3,t:[]}]}",null),
            new Case("key-final-merge-create","data modify storage fixture:dst merged{k:1} merge value {n:8}","merged{k:1}","merge","{n:8}","1","{a.b:{k:1,n:3},bad:[{a:[]},{a:0}],empty:[],emptyobj:{},ints:[I;1,2],kind:\"root\",made:{k:3,v:7},merged:{k:1,n:8},obj:{k:1,n:5,sub:{x:3}},rows:[{k:1,n:1,t:[1,2]},{k:2,n:2,t:[2,1]},{k:1,n:3,t:[]}]}",null),
            new Case("key-final-set","data modify storage fixture:dst obj{k:1} set value {k:1,n:6,sub:{x:3}}","obj{k:1}","set","{k:1,n:6,sub:{x:3}}","1","{a.b:{k:1,n:3},bad:[{a:[]},{a:0}],empty:[],emptyobj:{},ints:[I;1,2],kind:\"root\",made:{k:3,v:7},merged:{k:1,n:8},obj:{k:1,n:6,sub:{x:3}},rows:[{k:1,n:1,t:[1,2]},{k:2,n:2,t:[2,1]},{k:1,n:3,t:[]}]}",null),
            new Case("key-no-match-final","data modify storage fixture:dst obj{k:4} set value {k:4}","obj{k:4}","set","{k:4}","0","{a.b:{k:1,n:3},bad:[{a:[]},{a:0}],empty:[],emptyobj:{},ints:[I;1,2],kind:\"root\",made:{k:3,v:7},merged:{k:1,n:8},obj:{k:1,n:6,sub:{x:3}},rows:[{k:1,n:1,t:[1,2]},{k:2,n:2,t:[2,1]},{k:1,n:3,t:[]}]}",null),
            new Case("key-remove-miss","data remove storage fixture:dst obj{k:4}","obj{k:4}","remove",null,"0","{a.b:{k:1,n:3},bad:[{a:[]},{a:0}],empty:[],emptyobj:{},ints:[I;1,2],kind:\"root\",made:{k:3,v:7},merged:{k:1,n:8},obj:{k:1,n:6,sub:{x:3}},rows:[{k:1,n:1,t:[1,2]},{k:2,n:2,t:[2,1]},{k:1,n:3,t:[]}]}",null),
            new Case("key-remove-hit","data remove storage fixture:dst merged{k:1}","merged{k:1}","remove",null,"1","{a.b:{k:1,n:3},bad:[{a:[]},{a:0}],empty:[],emptyobj:{},ints:[I;1,2],kind:\"root\",made:{k:3,v:7},obj:{k:1,n:6,sub:{x:3}},rows:[{k:1,n:1,t:[1,2]},{k:2,n:2,t:[2,1]},{k:1,n:3,t:[]}]}",null),
            new Case("list-filter-set","data modify storage fixture:dst rows[{k:1}].n set value 8","rows[{k:1}].n","set","8","2","{a.b:{k:1,n:3},bad:[{a:[]},{a:0}],empty:[],emptyobj:{},ints:[I;1,2],kind:\"root\",made:{k:3,v:7},obj:{k:1,n:6,sub:{x:3}},rows:[{k:1,n:8,t:[1,2]},{k:2,n:2,t:[2,1]},{k:1,n:8,t:[]}]}",null),
            new Case("list-filter-merge","data modify storage fixture:dst rows[{t:[1,2]}] merge value {m:9}","rows[{t:[1,2]}]","merge","{m:9}","2","{a.b:{k:1,n:3},bad:[{a:[]},{a:0}],empty:[],emptyobj:{},ints:[I;1,2],kind:\"root\",made:{k:3,v:7},obj:{k:1,n:6,sub:{x:3}},rows:[{k:1,m:9,n:8,t:[1,2]},{k:2,m:9,n:2,t:[2,1]},{k:1,n:8,t:[]}]}",null),
            new Case("list-empty-pattern","data modify storage fixture:dst rows[{t:[]}].n set value 9","rows[{t:[]}].n","set","9","1","{a.b:{k:1,n:3},bad:[{a:[]},{a:0}],empty:[],emptyobj:{},ints:[I;1,2],kind:\"root\",made:{k:3,v:7},obj:{k:1,n:6,sub:{x:3}},rows:[{k:1,m:9,n:8,t:[1,2]},{k:2,m:9,n:2,t:[2,1]},{k:1,n:9,t:[]}]}",null),
            new Case("list-repeat-pattern","data modify storage fixture:dst rows[{t:[2,2]}].n set value 10","rows[{t:[2,2]}].n","set","10","2","{a.b:{k:1,n:3},bad:[{a:[]},{a:0}],empty:[],emptyobj:{},ints:[I;1,2],kind:\"root\",made:{k:3,v:7},obj:{k:1,n:6,sub:{x:3}},rows:[{k:1,m:9,n:10,t:[1,2]},{k:2,m:9,n:10,t:[2,1]},{k:1,n:9,t:[]}]}",null),
            new Case("list-pattern-too-long","data modify storage fixture:dst rows[{t:[2,2,2]}].n set value 11","rows[{t:[2,2,2]}].n","set","11","1","{a.b:{k:1,n:3},bad:[{a:[]},{a:0}],empty:[],emptyobj:{},ints:[I;1,2],kind:\"root\",made:{k:3,v:7},obj:{k:1,n:6,sub:{x:3}},rows:[{k:1,m:9,n:10,t:[1,2]},{k:2,m:9,n:10,t:[2,1]},{k:1,n:9,t:[]},{n:11,t:[2,2,2]}]}",null),
            new Case("list-filter-create","data modify storage fixture:dst rows[{k:3}].n set value 12","rows[{k:3}].n","set","12","1","{a.b:{k:1,n:3},bad:[{a:[]},{a:0}],empty:[],emptyobj:{},ints:[I;1,2],kind:\"root\",made:{k:3,v:7},obj:{k:1,n:6,sub:{x:3}},rows:[{k:1,m:9,n:10,t:[1,2]},{k:2,m:9,n:10,t:[2,1]},{k:1,n:9,t:[]},{n:11,t:[2,2,2]},{k:3,n:12}]}",null),
            new Case("list-filter-final-no-match","data modify storage fixture:dst rows[{k:4}] set value {k:4}","rows[{k:4}]","set","{k:4}","0","{a.b:{k:1,n:3},bad:[{a:[]},{a:0}],empty:[],emptyobj:{},ints:[I;1,2],kind:\"root\",made:{k:3,v:7},obj:{k:1,n:6,sub:{x:3}},rows:[{k:1,m:9,n:10,t:[1,2]},{k:2,m:9,n:10,t:[2,1]},{k:1,n:9,t:[]},{n:11,t:[2,2,2]},{k:3,n:12}]}",null),
            new Case("list-filter-set-empty","data modify storage fixture:dst empty[{k:1}] set value {k:2}","empty[{k:1}]","set","{k:2}","1","{a.b:{k:1,n:3},bad:[{a:[]},{a:0}],empty:[{k:2}],emptyobj:{},ints:[I;1,2],kind:\"root\",made:{k:3,v:7},obj:{k:1,n:6,sub:{x:3}},rows:[{k:1,m:9,n:10,t:[1,2]},{k:2,m:9,n:10,t:[2,1]},{k:1,n:9,t:[]},{n:11,t:[2,2,2]},{k:3,n:12}]}",null),
            new Case("list-filter-create-empty","data modify storage fixture:dst newrows[{k:5}].n set value 4","newrows[{k:5}].n","set","4","1","{a.b:{k:1,n:3},bad:[{a:[]},{a:0}],empty:[{k:2}],emptyobj:{},ints:[I;1,2],kind:\"root\",made:{k:3,v:7},newrows:[{k:5,n:4}],obj:{k:1,n:6,sub:{x:3}},rows:[{k:1,m:9,n:10,t:[1,2]},{k:2,m:9,n:10,t:[2,1]},{k:1,n:9,t:[]},{n:11,t:[2,2,2]},{k:3,n:12}]}",null),
            new Case("list-filter-final-merge-create","data modify storage fixture:dst rows[{k:4}] merge value {n:13}","rows[{k:4}]","merge","{n:13}","1","{a.b:{k:1,n:3},bad:[{a:[]},{a:0}],empty:[{k:2}],emptyobj:{},ints:[I;1,2],kind:\"root\",made:{k:3,v:7},newrows:[{k:5,n:4}],obj:{k:1,n:6,sub:{x:3}},rows:[{k:1,m:9,n:10,t:[1,2]},{k:2,m:9,n:10,t:[2,1]},{k:1,n:9,t:[]},{n:11,t:[2,2,2]},{k:3,n:12},{k:4,n:13}]}",null),
            new Case("list-filter-remove","data remove storage fixture:dst rows[{k:1}]","rows[{k:1}]","remove",null,"2","{a.b:{k:1,n:3},bad:[{a:[]},{a:0}],empty:[{k:2}],emptyobj:{},ints:[I;1,2],kind:\"root\",made:{k:3,v:7},newrows:[{k:5,n:4}],obj:{k:1,n:6,sub:{x:3}},rows:[{k:2,m:9,n:10,t:[2,1]},{n:11,t:[2,2,2]},{k:3,n:12},{k:4,n:13}]}",null),
            new Case("array-filter-not-list","data remove storage fixture:dst ints[{}]","ints[{}]","remove",null,"0","{a.b:{k:1,n:3},bad:[{a:[]},{a:0}],empty:[{k:2}],emptyobj:{},ints:[I;1,2],kind:\"root\",made:{k:3,v:7},newrows:[{k:5,n:4}],obj:{k:1,n:6,sub:{x:3}},rows:[{k:2,m:9,n:10,t:[2,1]},{n:11,t:[2,2,2]},{k:3,n:12},{k:4,n:13}]}",null),
            new Case("root-read-edit","data modify storage fixture:dst {kind:\"root\"}.obj.n set value 12","{kind:\"root\"}.obj.n","set","12","1","{a.b:{k:1,n:3},bad:[{a:[]},{a:0}],empty:[{k:2}],emptyobj:{},ints:[I;1,2],kind:\"root\",made:{k:3,v:7},newrows:[{k:5,n:4}],obj:{k:1,n:12,sub:{x:3}},rows:[{k:2,m:9,n:10,t:[2,1]},{n:11,t:[2,2,2]},{k:3,n:12},{k:4,n:13}]}",null),
            new Case("root-negative","data modify storage fixture:dst {kind:\"other\"}.obj.n set value 13","{kind:\"other\"}.obj.n","set","13","arguments.nbtpath.nothing_found:{kind:\"other\"}","{a.b:{k:1,n:3},bad:[{a:[]},{a:0}],empty:[{k:2}],emptyobj:{},ints:[I;1,2],kind:\"root\",made:{k:3,v:7},newrows:[{k:5,n:4}],obj:{k:1,n:12,sub:{x:3}},rows:[{k:2,m:9,n:10,t:[2,1]},{n:11,t:[2,2,2]},{k:3,n:12},{k:4,n:13}]}",null),
            new Case("root-terminal-set","data modify storage fixture:dst {kind:\"root\"} set value {kind:\"other\"}","{kind:\"root\"}","set","{kind:\"other\"}","0","{a.b:{k:1,n:3},bad:[{a:[]},{a:0}],empty:[{k:2}],emptyobj:{},ints:[I;1,2],kind:\"root\",made:{k:3,v:7},newrows:[{k:5,n:4}],obj:{k:1,n:12,sub:{x:3}},rows:[{k:2,m:9,n:10,t:[2,1]},{n:11,t:[2,2,2]},{k:3,n:12},{k:4,n:13}]}",null),
            new Case("root-terminal-remove","data remove storage fixture:dst {kind:\"root\"}","{kind:\"root\"}","remove",null,"0","{a.b:{k:1,n:3},bad:[{a:[]},{a:0}],empty:[{k:2}],emptyobj:{},ints:[I;1,2],kind:\"root\",made:{k:3,v:7},newrows:[{k:5,n:4}],obj:{k:1,n:12,sub:{x:3}},rows:[{k:2,m:9,n:10,t:[2,1]},{n:11,t:[2,2,2]},{k:3,n:12},{k:4,n:13}]}",null),
            new Case("root-merge","data modify storage fixture:dst {kind:\"root\"} merge value {rootMerged:1}","{kind:\"root\"}","merge","{rootMerged:1}","1","{a.b:{k:1,n:3},bad:[{a:[]},{a:0}],empty:[{k:2}],emptyobj:{},ints:[I;1,2],kind:\"root\",made:{k:3,v:7},newrows:[{k:5,n:4}],obj:{k:1,n:12,sub:{x:3}},rootMerged:1,rows:[{k:2,m:9,n:10,t:[2,1]},{n:11,t:[2,2,2]},{k:3,n:12},{k:4,n:13}]}",null),
            new Case("quoted-child","data modify storage fixture:dst \"a.b\"{k:1}.n set value 15","\"a.b\"{k:1}.n","set","15","1","{a.b:{k:1,n:15},bad:[{a:[]},{a:0}],empty:[{k:2}],emptyobj:{},ints:[I;1,2],kind:\"root\",made:{k:3,v:7},newrows:[{k:5,n:4}],obj:{k:1,n:12,sub:{x:3}},rootMerged:1,rows:[{k:2,m:9,n:10,t:[2,1]},{n:11,t:[2,2,2]},{k:3,n:12},{k:4,n:13}]}",null),
            new Case("source-ordered-filter","data modify storage fixture:dst copied append from storage fixture:src matches[{k:1}].n","copied","append","@matches[{k:1}].n","1","{a.b:{k:1,n:15},bad:[{a:[]},{a:0}],copied:[6,8],empty:[{k:2}],emptyobj:{},ints:[I;1,2],kind:\"root\",made:{k:3,v:7},newrows:[{k:5,n:4}],obj:{k:1,n:12,sub:{x:3}},rootMerged:1,rows:[{k:2,m:9,n:10,t:[2,1]},{n:11,t:[2,2,2]},{k:3,n:12},{k:4,n:13}]}",null),
            new Case("source-last-filter","data modify storage fixture:dst picked set from storage fixture:src matches[{k:1}].n","picked","set","@matches[{k:1}].n","1","{a.b:{k:1,n:15},bad:[{a:[]},{a:0}],copied:[6,8],empty:[{k:2}],emptyobj:{},ints:[I;1,2],kind:\"root\",made:{k:3,v:7},newrows:[{k:5,n:4}],obj:{k:1,n:12,sub:{x:3}},picked:8,rootMerged:1,rows:[{k:2,m:9,n:10,t:[2,1]},{n:11,t:[2,2,2]},{k:3,n:12},{k:4,n:13}]}",null),
            new Case("source-filter-merge","data modify storage fixture:dst fromMerged merge from storage fixture:src matches[{k:1}]","fromMerged","merge","@matches[{k:1}]","1","{a.b:{k:1,n:15},bad:[{a:[]},{a:0}],copied:[6,8],empty:[{k:2}],emptyobj:{},fromMerged:{k:1,n:8},ints:[I;1,2],kind:\"root\",made:{k:3,v:7},newrows:[{k:5,n:4}],obj:{k:1,n:12,sub:{x:3}},picked:8,rootMerged:1,rows:[{k:2,m:9,n:10,t:[2,1]},{n:11,t:[2,2,2]},{k:3,n:12},{k:4,n:13}]}",null),
            new Case("pattern-array-equality","data modify storage fixture:dst {ints:[I;1,2]}.obj.n set value 16","{ints:[I;1,2]}.obj.n","set","16","1","{a.b:{k:1,n:15},bad:[{a:[]},{a:0}],copied:[6,8],empty:[{k:2}],emptyobj:{},fromMerged:{k:1,n:8},ints:[I;1,2],kind:\"root\",made:{k:3,v:7},newrows:[{k:5,n:4}],obj:{k:1,n:16,sub:{x:3}},picked:8,rootMerged:1,rows:[{k:2,m:9,n:10,t:[2,1]},{n:11,t:[2,2,2]},{k:3,n:12},{k:4,n:13}]}",null),
            new Case("pattern-array-order","data modify storage fixture:dst {ints:[I;2,1]}.obj.n set value 17","{ints:[I;2,1]}.obj.n","set","17","arguments.nbtpath.nothing_found:{ints:[I;2,1]}","{a.b:{k:1,n:15},bad:[{a:[]},{a:0}],copied:[6,8],empty:[{k:2}],emptyobj:{},fromMerged:{k:1,n:8},ints:[I;1,2],kind:\"root\",made:{k:3,v:7},newrows:[{k:5,n:4}],obj:{k:1,n:16,sub:{x:3}},picked:8,rootMerged:1,rows:[{k:2,m:9,n:10,t:[2,1]},{n:11,t:[2,2,2]},{k:3,n:12},{k:4,n:13}]}",null),
            new Case("failure-partial-rollback","data modify storage fixture:dst bad[{}].a append value 1","bad[{}].a","append","1","commands.data.modify.expected_list","{a.b:{k:1,n:15},bad:[{a:[]},{a:0}],copied:[6,8],empty:[{k:2}],emptyobj:{},fromMerged:{k:1,n:8},ints:[I;1,2],kind:\"root\",made:{k:3,v:7},newrows:[{k:5,n:4}],obj:{k:1,n:16,sub:{x:3}},picked:8,rootMerged:1,rows:[{k:2,m:9,n:10,t:[2,1]},{n:11,t:[2,2,2]},{k:3,n:12},{k:4,n:13}]}","{a.b:{k:1,n:15},bad:[{a:[1]},{a:0}],copied:[6,8],empty:[{k:2}],emptyobj:{},fromMerged:{k:1,n:8},ints:[I;1,2],kind:\"root\",made:{k:3,v:7},newrows:[{k:5,n:4}],obj:{k:1,n:16,sub:{x:3}},picked:8,rootMerged:1,rows:[{k:2,m:9,n:10,t:[2,1]},{n:11,t:[2,2,2]},{k:3,n:12},{k:4,n:13}]}")
    );
    public static final List<Read> READS=List.of(
            new Read("rows[{k:3}].n","[12]"),
            new Read("rows[{k:2}].t[]","[2,1]"),
            new Read("obj{sub:{x:3}}.n","[16]"),
            new Read("{kind:\"root\"}.picked","[8]"),
            new Read("\"a.b\"{k:1}.n","[15]"),
            new Read("rows[{t:[1,2]}].n","[10]"),
            new Read("rows[{k:99}].n","arguments.nbtpath.nothing_found:rows[{k:99}]"),
            new Read("{kind:\"other\"}.obj.n","arguments.nbtpath.nothing_found:{kind:\"other\"}"),
            new Read("rows[{k:2}].x.y","arguments.nbtpath.nothing_found:rows[{k:2}].x"),
            new Read("rows[{k:2}].t[].foo[]","arguments.nbtpath.nothing_found:rows[{k:2}].t[].foo"),
            new Read("ints[{}]","arguments.nbtpath.nothing_found:ints[{}]")
    );
    private static String status(StockStoragePath.Failure failed){
        return failed.key+(failed.path==null?"":":"+failed.path);
    }
    public static void main(String[] args){
        CompoundTag src=(CompoundTag)tag(SRC),dst=(CompoundTag)tag(DST);
        for(var row:CASES){
            List<Tag> values=row.value()==null?List.of():row.value().startsWith("@")?
                    StockStoragePath.findRequired(src,row.value().substring(1)):List.of(tag(row.value()));
            try{
                var result=StockStoragePath.edit(dst,row.path(),row.action(),values,0);
                if(!Integer.toString(result.count()).equals(row.status()))throw new AssertionError(row.label()+" count "+result.count());
                if(result.count()!=0)dst=(CompoundTag)result.value();
            }catch(StockStoragePath.Failure failure){
                if(!status(failure).equals(row.status()))throw new AssertionError(row.label()+" failure "+status(failure));
            }
            if(!dst.equals(tag(row.after())))throw new AssertionError(row.label()+" state "+CommandSnbtPrefix.print(dst));
            if(row.nativeAfter()!=null&&dst.equals(tag(row.nativeAfter())))throw new AssertionError("partial native failed mutation leaked");
        }
        for(var row:READS){
            try{
                var found=StockStoragePath.findRequired(dst,row.path());
                if(!row.status().startsWith("[")||!found.equals(((ListTag)tag(row.status())).elements()))
                    throw new AssertionError(row.path()+" found "+found);
            }catch(StockStoragePath.Failure failure){
                if(!status(failure).equals(row.status()))throw new AssertionError(row.path()+" failure "+status(failure));
            }
        }
        System.out.println("33 native filter edit counts/diagnostics, 32 native post-states + staged rollback, 11 native reads exact");
    }
}
