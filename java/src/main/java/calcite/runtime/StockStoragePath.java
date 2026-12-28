package calcite.runtime;

// Port of the stock subset of MIT Calcite nbt/path.calx and
// world/command_storage.calx. Copyright (c) 2026 Aaen Studios.

import calcite.command.CommandNbtPath;
import calcite.world.CommandSnbtPrefix;
import calcite.wire.NbtCodec.*;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Immutable staged data-path edits: publish through the existing storage owner
 * only on success. No change to file or rescue-journal ownership. */
final class StockStoragePath {
    private StockStoragePath() {}
    private record Step(String key,Integer index,boolean all,CompoundTag pattern,boolean root,int end) {}
    private record Path(String text,List<Step> steps) {}
    private enum Keep {COUNT,ALL,ONE}
    private static final class Search {
        // All modes traverse the same pattern/depth/match budget. A singular
        // consumer needs cardinality, not a materialized list of other values.
        final Keep mode;
        final List<Tag> values;
        Tag only;
        int reached,count;
        Search(Keep mode){this.mode=mode;values=mode==Keep.ALL?new ArrayList<>():null;}
        boolean keepsAll(){return mode==Keep.ALL;}
        boolean wantsOnly(int n){return mode==Keep.ONE&&count==0&&n==1;}
        void hit(Tag value){if(keepsAll()){count++;values.add(value);}else hits(1,value);}
        void hits(int n,Tag value){
            if(n==0)return;
            if(mode==Keep.ONE)only=wantsOnly(n)?value:null;
            count+=n;
        }
    }
    static final class CountQuery {
        private final Path path;
        private CountQuery(Path path){this.path=path;}
        int count(Tag data){
            var search=new Search(Keep.COUNT);
            find(data,path.steps(),0,search,new Match());
            return search.count;
        }
        java.util.OptionalInt singleNumericInt(Tag data){
            var search=new Search(Keep.ONE);
            find(data,path.steps(),0,search,new Match());
            if(search.count!=1)return java.util.OptionalInt.empty();
            // Native StoredNumberAccess uses Number.intValue, not the
            // floor conversion of a data-get command result.
            Tag tag=search.only;
            return switch(tag){
                case ByteTag b -> java.util.OptionalInt.of(b.value());
                case ShortTag n -> java.util.OptionalInt.of(n.value());
                case IntTag n -> java.util.OptionalInt.of(n.value());
                case LongTag n -> java.util.OptionalInt.of((int)n.value());
                case FloatTag n -> java.util.OptionalInt.of((int)n.value());
                case DoubleTag n -> java.util.OptionalInt.of((int)n.value());
                default -> java.util.OptionalInt.empty();
            };
        }
    }
    static CountQuery countQuery(String text){return new CountQuery(path(text));}
    private static final class Run {
        final boolean[] found;
        final Match match=new Match();
        Run(int steps){found=new boolean[steps];}
    }
    record Changed(Tag value,int count) {}
    static final class Failure extends RuntimeException {
        private static final long serialVersionUID=1L;
        final String key;
        final Tag value;
        final Integer index;
        final String path;
        private Failure(String key,Tag value,Integer index){this(key,value,index,null);}
        private Failure(String key,Tag value,Integer index,String path){super(key,null,false,false);this.key=key;this.value=value;this.index=index;this.path=path;}
    }
    private enum Edit {SET,REMOVE,INSERT,MERGE}
    private record Operation(Edit edit,List<Tag> sources,int index) {}

    static CompoundTag merge(CompoundTag base,CompoundTag add) {
        LinkedHashMap<String,Tag> fields=null;
        for(var entry:add.children().entrySet()){
            String key=entry.getKey();Tag prior=base.children().get(key),value=entry.getValue();
            Tag next=value instanceof CompoundTag b&&prior instanceof CompoundTag a?merge(a,b):value;
            if(sameLeaf(prior,next))continue;
            if(fields==null)fields=new LinkedHashMap<>(base.children());
            fields.put(key,next);
        }
        return fields==null?base:new CompoundTag(fields);
    }

    // Keep parser syntax and storage budgets independent of the evaluator.
    private static Path path(String input) {
        if(input.length()>4096)throw new IllegalArgumentException("path exceeds stock parser budget");
        CommandNbtPath.Prefix parsed;
        try {parsed=CommandNbtPath.savedPrefix(input);}
        catch(UnsupportedOperationException unported){throw new IllegalArgumentException("unsupported path",unported);}
        if(parsed.path()==null||!parsed.path().equals(input)||input.isEmpty())throw new IllegalArgumentException("invalid path");
        var out=new ArrayList<Step>();int i=0;
        while(i<input.length()) {
            char c=input.charAt(i);
            if(c=='.'){i++;continue;}
            if(c=='[') {
                if(i+1<input.length()&&input.charAt(i+1)=='{'){
                    var pattern=patternAt(input,i+1);i=pattern.end();
                    if(i>=input.length()||input.charAt(i++)!=']')throw new IllegalArgumentException("unclosed match");
                    out.add(new Step(null,null,false,(CompoundTag)pattern.value(),false,i));
                }else{
                    int end=input.indexOf(']',i+1);if(end<0)throw new IllegalArgumentException("unclosed index");
                    String n=input.substring(i+1,end);i=end+1;
                    out.add(new Step(null,n.isEmpty()?null:Integer.valueOf(n),n.isEmpty(),null,false,i));
                }
            } else if(c=='{') {
                if(!out.isEmpty())throw new IllegalArgumentException("matched root must be first");
                var pattern=patternAt(input,i);i=pattern.end();
                out.add(new Step(null,null,false,(CompoundTag)pattern.value(),true,i));
            } else {
                String key;
                if(c=='"'||c=='\'') {
                    char quote=c;var b=new StringBuilder();i++;
                    while(i<input.length()&&input.charAt(i)!=quote){
                        char n=input.charAt(i++);if(n=='\\'&&i<input.length())n=input.charAt(i++);b.append(n);
                    }
                    if(i==input.length())throw new IllegalArgumentException("unclosed key");i++;key=b.toString();
                }else{
                    int start=i;while(i<input.length()&&".[]{}".indexOf(input.charAt(i))<0)i++;
                    if(i==start)throw new IllegalArgumentException("invalid path key");
                    key=input.substring(start,i);
                }
                CompoundTag match=null;
                if(i<input.length()&&input.charAt(i)=='{'){
                    var pattern=patternAt(input,i);i=pattern.end();match=(CompoundTag)pattern.value();
                }
                out.add(new Step(key,null,false,match,false,i));
            }
            if(out.size()>calcite.wire.NbtCodec.DEFAULT_LIMITS.depth())throw new IllegalArgumentException("path depth exceeds stock NBT budget");
        }
        return new Path(input,List.copyOf(out));
    }
    private static CommandSnbtPrefix.Read patternAt(String input,int at){
        var result=CommandSnbtPrefix.read(input,at).orElseThrow(()->new IllegalArgumentException("invalid match"));
        if(result.translation()!=null||!(result.value() instanceof CompoundTag))throw new IllegalArgumentException("invalid compound match");
        return result;
    }
    private static Failure nothing(Path path,int at){
        int end=path.steps().get(at).end();
        // Native reuses the [] node identity, so its last end wins.
        if(path.steps().get(at).all())for(var step:path.steps())if(step.all())end=step.end();
        return new Failure("arguments.nbtpath.nothing_found",null,null,path.text().substring(0,end));
    }
    private static final class Match {
        // Bounded partial-list traversal even for repeated nested patterns.
        private int remaining=1_000_000;
        boolean test(Tag expected,Tag actual){
            if(--remaining<0)throw new IllegalArgumentException("NBT match work exceeds stock budget");
            if(actual==null||expected.type()!=actual.type())return false;
            if(expected instanceof CompoundTag want&&actual instanceof CompoundTag have){
                if(have.children().size()<want.children().size())return false;
                for(var field:want.children().entrySet())
                    if(!test(field.getValue(),have.children().get(field.getKey())))return false;
                return true;
            }
            if(expected instanceof ListTag want&&actual instanceof ListTag have){
                int wanted=want.elements().size(),available=have.elements().size();
                if(wanted==0)return available==0;
                if(available<wanted)return false;
                for(int i=0;i<wanted;i++){
                    var w=logicalItem(want,i);boolean hit=false;
                    for(int j=0;j<available;j++)if(test(w,logicalItem(have,j))){hit=true;break;}
                    if(!hit)return false;
                }
                return true;
            }
            return expected.equals(actual);
        }
    }

    record Singular(int count,Tag value){}
    static Singular single(Tag value,String text){return single(value,text,false);}
    static Singular singleRequired(Tag value,String text){return single(value,text,true);}
    private static Singular single(Tag value,String text,boolean required){
        var path=path(text);var search=new Search(Keep.ONE);
        find(value,path.steps(),0,search,new Match());
        if(required&&search.count==0)throw nothing(path,search.reached);
        return new Singular(search.count,search.count==1?search.only:null);
    }

    static List<Tag> find(Tag value,String text){return find(value,text,false);}
    static List<Tag> findRequired(Tag value,String text){return find(value,text,true);}
    private static List<Tag> find(Tag value,String text,boolean required){
        var path=path(text);var search=new Search(Keep.ALL);
        find(value,path.steps(),0,search,new Match());
        if(required&&search.values.isEmpty())throw nothing(path,search.reached);
        return List.copyOf(search.values);
    }
    private static void find(Tag value,List<Step> path,int at,Search search,Match match){
        if(value==null)return;
        search.reached=Math.max(search.reached,at);
        if(at==path.size()){search.hit(value);return;}
        var step=path.get(at);
        if(step.root()){
            if(value instanceof CompoundTag&&match.test(step.pattern(),value))find(value,path,at+1,search,match);
            return;
        }
        if(step.key()!=null){
            if(value instanceof CompoundTag c){
                Tag child=c.children().get(step.key());
                if(step.pattern()==null||match.test(step.pattern(),child))find(child,path,at+1,search,match);
            }
            return;
        }
        if(step.pattern()!=null&&!(value instanceof ListTag))return;
        if(value instanceof ListTag list){
            int n=list.elements().size();
            if(!search.keepsAll()&&at+1==path.size()&&step.pattern()==null){
                int i=step.all()?0:index(step.index(),n),hits=step.all()?n:i>=0?1:0;
                search.hits(hits,search.wantsOnly(hits)?logicalItem(list,i):null);
                return;
            }
            // Native Tag.List is already logical. Java's stored list may
            // contain physical compound wrappers; unwrap exactly one at
            // the visited element, never build an unrelated full list.
            if(step.all()||step.pattern()!=null){
                for(int i=0;i<n;i++){
                    Tag v=logicalItem(list,i);
                    if(step.pattern()==null||match.test(step.pattern(),v))find(v,path,at+1,search,match);
                }
            }else{
                int i=index(step.index(),n);
                if(i>=0)find(logicalItem(list,i),path,at+1,search,match);
            }
            return;
        }
        int arraySize=primitiveSize(value);
        if(arraySize>=0){
            if(!search.keepsAll()&&at+1==path.size()){
                int i=step.all()?0:index(step.index(),arraySize),hits=step.all()?arraySize:i>=0?1:0;
                search.hits(hits,search.wantsOnly(hits)?arrayElement(value,i):null);
                return;
            }
            if(search.mode==Keep.COUNT)return;
            int i=step.all()?-1:index(step.index(),arraySize);
            if(step.all()?arraySize==0:i<0)return;
            if(at+1!=path.size()){
                search.reached=Math.max(search.reached,at+1);
                return; // numeric array elements have no NBT path children
            }
            if(step.all())for(int n=0;n<arraySize;n++)search.hit(arrayElement(value,n));
            else search.hit(arrayElement(value,i));
        }
    }

    static Changed edit(CompoundTag data,String text,String action,List<Tag> sources,int index) {
        Operation op=switch(action){
            case "set"->new Operation(Edit.SET,List.of(sources.getLast()),0);
            case "remove"->new Operation(Edit.REMOVE,List.of(),0);
            case "append","prepend","insert"->new Operation(Edit.INSERT,List.copyOf(sources),
                    action.equals("append")?-1:action.equals("prepend")?0:index);
            case "merge"->{
                var combined=new CompoundTag(Map.of());
                for(Tag source:sources) {
                    if(!(source instanceof CompoundTag value))throw failure("commands.data.modify.expected_object",source);
                    combined=merge(combined,value);
                }
                yield new Operation(Edit.MERGE,List.of(combined),0);
            }
            default->throw new IllegalArgumentException("unsupported data operation");
        };
        var path=path(text);var run=new Run(path.steps().size());
        var changed=update(data,path.steps(),0,op,run);
        if(op.edit()!=Edit.REMOVE)for(int i=0;i<run.found.length-1;i++)if(!run.found[i])throw nothing(path,i);
        return changed;
    }

    private static Changed update(Tag current,List<Step> path,int at,Operation op,Run run) {
        if(at==path.size())return leaf(current,op);
        var step=path.get(at);
        boolean last=at+1==path.size(),set=op.edit()==Edit.SET,remove=op.edit()==Edit.REMOVE;
        if(step.root()){
            if(last&&(set||remove))return new Changed(current,0);
            if(!(current instanceof CompoundTag)||!run.match.test(step.pattern(),current))return new Changed(current,0);
            run.found[at]=true;
            return update(current,path,at+1,op,run);
        }
        if(current==null){
            if(op.edit()==Edit.REMOVE)return new Changed(null,0);
            current=step.key()!=null?new CompoundTag(Map.of()):new ListTag(0,List.of());
        }
        if(step.key()!=null){
            if(!(current instanceof CompoundTag compound))return new Changed(current,0);
            Tag original=compound.children().get(step.key()),child=original;
            if(step.pattern()!=null){
                if(child==null){
                    if(remove||last&&set)return new Changed(current,0);
                    child=step.pattern();
                }else if(!run.match.test(step.pattern(),child))return new Changed(current,0);
            }else if(child==null&&remove)return new Changed(current,0);
            run.found[at]=true;
            var changed=update(child,path,at+1,op,run);
            if(sameLeaf(original,changed.value()))return new Changed(current,changed.count());
            var fields=new LinkedHashMap<>(compound.children());
            if(changed.value()==null)fields.remove(step.key());
            else fields.put(step.key(),changed.value());
            return new Changed(new CompoundTag(fields),changed.count());
        }
        if(step.pattern()!=null&&!(current instanceof ListTag))return new Changed(current,0);
        int arraySize=primitiveSize(current);
        if(arraySize>=0)return updatePrimitive(current,arraySize,step,at,last,op,run);
        if(!(current instanceof ListTag list))return new Changed(current,0);
        int n=list.elements().size();
        if(step.pattern()==null&&!step.all()){
            int i=index(step.index(),n);
            if(i<0)return new Changed(current,0);
            run.found[at]=true;
            Tag before=logicalItem(list,i);
            var changed=update(before,path,at+1,op,run);
            if(sameLeaf(before,changed.value())&&canonicalList(list))return new Changed(current,changed.count());
            return new Changed(replaceListItem(list,i,changed.value()),changed.count());
        }
        if(n==0&&step.pattern()==null&&step.all()&&!remove){
            // Native getOrCreateTag makes one suitable element for [] on a
            // previously empty list. For a last set, the element is the value.
            run.found[at]=true;
            var changed=update(null,path,at+1,op,run);
            return changed.value()==null?new Changed(current,changed.count()):
                    new Changed(logicalList(List.of(changed.value())),changed.count());
        }
        // Only allocate the staged list after the first actual changed
        // element. Until then, the immutable parent's physical children are
        // already the native logical traversal's source.
        ArrayList<Tag> result=null;int count=0;boolean hit=false;
        for(int i=0;i<n;i++){
            Tag before=logicalItem(list,i),after=before;
            if(step.pattern()==null||run.match.test(step.pattern(),before)){
                hit=true;run.found[at]=true;
                var change=update(before,path,at+1,op,run);
                after=change.value();count+=change.count();
            }
            if(result==null&&!sameLeaf(before,after))result=copyLogicalPrefix(list,i,n);
            if(result!=null&&after!=null)result.add(after);
        }
        if(step.pattern()!=null&&!hit&&!remove&&(!last||!set||n==0)){
            run.found[at]=true;
            var changed=update(last&&set?null:step.pattern(),path,at+1,op,run);
            count+=changed.count();
            if(changed.value()!=null){
                if(result==null)result=copyLogicalPrefix(list,n,n+1);
                result.add(changed.value());
            }
        }
        if(result==null){
            if(canonicalList(list))return new Changed(current,count);
            result=copyLogicalPrefix(list,n,n);
        }
        return new Changed(logicalList(result),count);
    }

    private static ArrayList<Tag> copyLogicalPrefix(ListTag list,int end,int capacity){
        var result=new ArrayList<Tag>(capacity);
        for(int i=0;i<end;i++)result.add(logicalItem(list,i));
        return result;
    }
    private static boolean canonicalList(ListTag list){
        int n=list.elements().size();
        if(n==0)return list.elementType()==0;
        if(list.elementType()!=10)return true;
        int type=logicalItem(list,0).type();boolean mixed=false;
        for(int i=0;i<n;i++){
            Tag logical=logicalItem(list,i),raw=list.elements().get(i);
            if(logical.type()!=type)mixed=true;
            if(!canonicalCompoundElement(raw,logical))return false;
        }
        return mixed||type==10;
    }
    private static boolean canonicalCompoundElement(Tag raw,Tag logical){
        return logical instanceof CompoundTag&&!wrapper(logical)?raw==logical:wrapper(raw);
    }
    /** Reuse the immutable physical backing element references when an
     * indexed edit keeps a canonical list's raw element type. Determine
     * the new type in logical order, including collapse after removal. */
    private static ListTag replaceListItem(ListTag list,int index,Tag next){
        int n=list.elements().size(),length=n-(next==null?1:0);
        if(length==0)return new ListTag(0,List.of());
        if(list.elementType()!=10&&(next==null||next.type()==list.elementType())){
            var physical=new ArrayList<>(list.elements());
            if(next==null)physical.remove(index);else physical.set(index,next);
            return new ListTag(list.elementType(),physical);
        }
        int type=0;boolean mixed=false,canonical=list.elementType()==10;
        for(int i=0;i<n;i++){
            if(i==index&&next==null)continue;
            Tag logical=i==index?next:logicalItem(list,i);
            if(type==0)type=logical.type();else if(type!=logical.type())mixed=true;
            if(i!=index&&canonical&&!canonicalCompoundElement(list.elements().get(i),logical))canonical=false;
        }
        if((mixed||type==10)&&canonical){
            var raw=new ArrayList<>(list.elements());
            if(next==null)raw.remove(index);else raw.set(index,wrapLogical(next));
            return new ListTag(10,raw);
        }
        var values=new ArrayList<Tag>(length);
        for(int i=0;i<n;i++){
            if(i==index){if(next!=null)values.add(next);}
            else values.add(logicalItem(list,i));
        }
        return logicalList(values);
    }
    /** Identity or exact leaf bytes; do not reuse Compound/List values on
     * equals(), which can ignore map insertion order or wrapper spelling. */
    private static boolean sameLeaf(Tag left,Tag right){
        if(left==right)return true;
        if(left==null||right==null||left.type()!=right.type()||left instanceof CompoundTag||left instanceof ListTag)return false;
        if(left instanceof FloatTag a&&right instanceof FloatTag b)return Float.floatToRawIntBits(a.value())==Float.floatToRawIntBits(b.value());
        if(left instanceof DoubleTag a&&right instanceof DoubleTag b)return Double.doubleToRawLongBits(a.value())==Double.doubleToRawLongBits(b.value());
        return left.equals(right);
    }

    /** Native numeric array set/remove operates on the primitive value
     * directly. Preserve type-sensitive change counts even when the new
     * number narrows to an identical stored element; keep immutable staged
     * rollback for invalid values. No boxing of an unrelated full array. */
    private static Changed updatePrimitive(Tag current,int size,Step step,int at,boolean last,Operation op,Run run){
        int i=step.all()?-1:index(step.index(),size);
        boolean present=step.all()?size>0:i>=0;
        if(!last){
            if(present)run.found[at]=true;
            return new Changed(current,0); // numbers hold no child steps
        }
        if(op.edit()==Edit.SET){
            Tag chosen=op.sources().getLast(),numeric=asArrayNumber(current,chosen);
            if(!present){
                // Native empty array [] assignment returns one even when
                // the attempted value is a non-number. No bytes then change.
                if(step.all())return new Changed(numeric==null?current:arrayFilled(current,1,numeric),1);
                return new Changed(current,0);
            }
            run.found[at]=true;
            if(numeric==null)return new Changed(current,0);
            if(!step.all()){
                Tag before=arrayElement(current,i);
                if(before.equals(chosen))return new Changed(current,0);
                return new Changed(before.equals(numeric)?current:arraySet(current,i,numeric),1);
            }
            // Native set_tag(AllElements) compares the source tag before
            // conversion, but stores converted numeric elements.
            int physicallyDifferent=arrayDifferences(current,numeric,size);
            int count=chosen.type()==numeric.type()?physicallyDifferent:size;
            return new Changed(physicallyDifferent==0?current:arrayFilled(current,size,numeric),count);
        }
        if(!present)return new Changed(current,0);
        run.found[at]=true;
        if(op.edit()==Edit.REMOVE)return new Changed(step.all()?arrayEmpty(current):arrayRemoved(current,i),step.all()?size:1);
        // Insert/Merge selecting a primitive element as the target gives
        // native ExpectedList/ExpectedObject on the first selected number.
        return leaf(arrayElement(current,step.all()?0:i),op);
    }
    private static Tag arrayElement(Tag current,int index){
        if(current instanceof ByteArrayTag bytes)return new ByteTag(bytes.get(index));
        if(current instanceof IntArrayTag ints)return new IntTag(ints.get(index));
        return new LongTag(((LongArrayTag)current).get(index));
    }
    private static Tag arraySet(Tag current,int index,Tag number){
        if(current instanceof ByteArrayTag bytes){var a=bytes.value();a[index]=((ByteTag)number).value();return new ByteArrayTag(a);}
        if(current instanceof IntArrayTag ints){var a=ints.value();a[index]=((IntTag)number).value();return new IntArrayTag(a);}
        var a=((LongArrayTag)current).value();a[index]=((LongTag)number).value();return new LongArrayTag(a);
    }
    private static int arrayDifferences(Tag current,Tag number,int size){
        int n=0;
        if(current instanceof ByteArrayTag bytes){
            byte wanted=((ByteTag)number).value();for(int i=0;i<size;i++)if(bytes.get(i)!=wanted)n++;
        }else if(current instanceof IntArrayTag ints){
            int wanted=((IntTag)number).value();for(int i=0;i<size;i++)if(ints.get(i)!=wanted)n++;
        }else{
            var longs=(LongArrayTag)current;long wanted=((LongTag)number).value();for(int i=0;i<size;i++)if(longs.get(i)!=wanted)n++;
        }
        return n;
    }
    private static Tag arrayEmpty(Tag current){
        if(current instanceof ByteArrayTag)return new ByteArrayTag(new byte[0]);
        if(current instanceof IntArrayTag)return new IntArrayTag(new int[0]);
        return new LongArrayTag(new long[0]);
    }
    private static Tag arrayFilled(Tag current,int size,Tag number){
        if(current instanceof ByteArrayTag){var a=new byte[size];java.util.Arrays.fill(a,((ByteTag)number).value());return new ByteArrayTag(a);}
        if(current instanceof IntArrayTag){var a=new int[size];java.util.Arrays.fill(a,((IntTag)number).value());return new IntArrayTag(a);}
        var a=new long[size];java.util.Arrays.fill(a,((LongTag)number).value());return new LongArrayTag(a);
    }
    private static Tag arrayRemoved(Tag current,int index){
        if(current instanceof ByteArrayTag bytes){
            var out=new byte[bytes.length()-1];var in=bytes.value();
            System.arraycopy(in,0,out,0,index);System.arraycopy(in,index+1,out,index,out.length-index);return new ByteArrayTag(out);
        }
        if(current instanceof IntArrayTag ints){
            var out=new int[ints.length()-1];var in=ints.value();
            System.arraycopy(in,0,out,0,index);System.arraycopy(in,index+1,out,index,out.length-index);return new IntArrayTag(out);
        }
        var longs=(LongArrayTag)current;var out=new long[longs.length()-1];var in=longs.value();
        System.arraycopy(in,0,out,0,index);System.arraycopy(in,index+1,out,index,out.length-index);return new LongArrayTag(out);
    }

    private static Changed leaf(Tag current,Operation op){
        return switch(op.edit()){
            case SET -> {
                Tag v=op.sources().getLast();
                yield new Changed(sameLeaf(current,v)?current:v,logicalEquals(current,v)?0:1);
            }
            case REMOVE -> new Changed(null,current==null?0:1);
            case MERGE -> {
                var add=(CompoundTag)op.sources().getFirst();
                if(current==null)current=new CompoundTag(Map.of());
                if(!(current instanceof CompoundTag compound))throw failure("commands.data.modify.expected_object",current);
                var next=merge(compound,add);
                yield new Changed(next,logicalEquals(next,compound)?0:1);
            }
            case INSERT -> insert(current,op);
        };
    }

    private static Changed insert(Tag current,Operation op) {
        if(current==null)current=new ListTag(0,List.of());
        int arraySize=primitiveSize(current);
        if(arraySize>=0)return arrayInsert(current,arraySize,op);
        var values=elements(current);
        if(values==null)throw failure("commands.data.modify.expected_list",current);
        var result=new ArrayList<Tag>(values);
        long at=op.index()<0?(long)values.size()+op.index()+1:op.index();
        int inserted=0;
        for(Tag value:op.sources()){
            if(at<0||at>result.size())throw new Failure("commands.data.modify.invalid_index",null,(int)at);
            result.add((int)at++,value);inserted++;
        }
        return new Changed(logicalList(result),inserted==0?0:1);
    }
    private static Changed arrayInsert(Tag current,int size,Operation op){
        var values=new ArrayList<Tag>();
        for(Tag value:op.sources()){
            Tag numeric=asArrayNumber(current,value);
            if(numeric!=null)values.add(numeric); // native ignores non-numbers before looking at the index
        }
        if(values.isEmpty())return new Changed(current,0);
        long at=op.index()<0?(long)size+op.index()+1:op.index();
        if(at<0||at>size)throw new Failure("commands.data.modify.invalid_index",null,(int)at);
        int offset=(int)at,n=values.size(),length=Math.addExact(size,n);
        Tag changed;
        if(current instanceof ByteArrayTag bytes){
            var in=bytes.value();var out=new byte[length];
            System.arraycopy(in,0,out,0,offset);System.arraycopy(in,offset,out,offset+n,size-offset);
            for(int i=0;i<n;i++)out[offset+i]=((ByteTag)values.get(i)).value();changed=new ByteArrayTag(out);
        }else if(current instanceof IntArrayTag ints){
            var in=ints.value();var out=new int[length];
            System.arraycopy(in,0,out,0,offset);System.arraycopy(in,offset,out,offset+n,size-offset);
            for(int i=0;i<n;i++)out[offset+i]=((IntTag)values.get(i)).value();changed=new IntArrayTag(out);
        }else{
            var in=((LongArrayTag)current).value();var out=new long[length];
            System.arraycopy(in,0,out,0,offset);System.arraycopy(in,offset,out,offset+n,size-offset);
            for(int i=0;i<n;i++)out[offset+i]=((LongTag)values.get(i)).value();changed=new LongArrayTag(out);
        }
        return new Changed(changed,1);
    }

    private static Failure failure(String key,Tag value){return new Failure(key,value,null);}
    private static int index(int raw,int size) {
        long at=raw<0?(long)size+raw:raw;
        return at<0||at>=size?-1:(int)at;
    }
    private static int primitiveSize(Tag value){
        if(value instanceof ByteArrayTag bytes)return bytes.length();
        if(value instanceof IntArrayTag ints)return ints.length();
        if(value instanceof LongArrayTag longs)return longs.length();
        return -1;
    }
    static List<Tag> elements(Tag value) {
        if(value instanceof ListTag list){
            return list.elementType()==10?new LogicalListView(list):list.elements();
        }
        var out=new ArrayList<Tag>();
        if(value instanceof ByteArrayTag array)for(byte n:array.value())out.add(new ByteTag(n));
        else if(value instanceof IntArrayTag array)for(int n:array.value())out.add(new IntTag(n));
        else if(value instanceof LongArrayTag array)for(long n:array.value())out.add(new LongTag(n));
        else return null;
        return out;
    }
    private static final class LogicalListView extends java.util.AbstractList<Tag> implements java.util.RandomAccess{
        private final ListTag list;
        LogicalListView(ListTag list){this.list=list;}
        @Override public Tag get(int i){return logicalItem(list,i);}
        @Override public int size(){return list.elements().size();}
    }
    private static Tag logicalItem(ListTag list,int index){
        Tag item=list.elements().get(index);
        return list.elementType()==10&&wrapper(item)?((CompoundTag)item).children().get(""):item;
    }
    private static Tag wrapLogical(Tag value){
        return !(value instanceof CompoundTag)||wrapper(value)?new CompoundTag(Map.of("",value)):value;
    }
    private static boolean wrapper(Tag item){
        return item instanceof CompoundTag c&&c.children().size()==1&&c.children().containsKey("");
    }
    /** Native identifyRawElementType/wrapIfNeeded. A heterogeneous list uses
     * compounds on disk; even a homogeneous compound list must escape actual
     * sole-empty-key compounds so their logical key is not lost on read. */
    private static ListTag logicalList(List<Tag> values){
        int type=values.isEmpty()?0:values.getFirst().type();
        for(Tag value:values)if(value.type()!=type){type=10;break;}
        if(type!=10)return new ListTag(type,values);
        ArrayList<Tag> encoded=null;
        for(int i=0;i<values.size();i++){
            Tag value=values.get(i);
            if(!(value instanceof CompoundTag)||wrapper(value)){
                if(encoded==null)encoded=new ArrayList<>(values);
                encoded.set(i,new CompoundTag(Map.of("",value)));
            }
        }
        return new ListTag(10,encoded==null?values:encoded);
    }

    /** java_equals on logical NBT; physical list kind/wrapper spelling is
     * not observable to NbtPath after a native binary read. */
    static boolean logicalEquals(Tag left,Tag right){
        if(left==right)return true;
        if(left==null||right==null||left.type()!=right.type())return false;
        if(left instanceof CompoundTag a&&right instanceof CompoundTag b){
            if(a.children().size()!=b.children().size())return false;
            for(var entry:a.children().entrySet())
                if(!logicalEquals(entry.getValue(),b.children().get(entry.getKey())))return false;
            return true;
        }
        if(left instanceof ListTag a&&right instanceof ListTag b){
            int n=a.elements().size();
            if(n!=b.elements().size())return false;
            for(int i=0;i<n;i++)if(!logicalEquals(logicalItem(a,i),logicalItem(b,i)))return false;
            return true;
        }
        return left.equals(right);
    }

    private static Tag asArrayNumber(Tag array,Tag value){
        if(value instanceof FloatTag f)return asArrayFloat(array,f.value());
        if(value instanceof DoubleTag d)return asArrayFloat(array,d.value());
        long number;
        if(value instanceof ByteTag n)number=n.value();
        else if(value instanceof ShortTag n)number=n.value();
        else if(value instanceof IntTag n)number=n.value();
        else if(value instanceof LongTag n)number=n.value();
        else return null;
        if(array instanceof ByteArrayTag)return new ByteTag((byte)number);
        if(array instanceof IntArrayTag)return new IntTag((int)number);
        return new LongTag(number);
    }
    private static Tag asArrayFloat(Tag array,double value){
        double floor=Math.floor(value);
        if(array instanceof ByteArrayTag)
            return new ByteTag((byte)Math.max(Byte.MIN_VALUE,Math.min(Byte.MAX_VALUE,(int)floor)));
        if(array instanceof IntArrayTag)return new IntTag((int)floor);
        return new LongTag((long)floor);
    }
}
