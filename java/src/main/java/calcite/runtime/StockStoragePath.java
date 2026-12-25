package calcite.runtime;

// Port of the ordinary, homogeneous subset of MIT Calcite nbt/path.calx and
// world/command_storage.calx. Copyright (c) 2026 Aaen Studios.

import calcite.command.CommandNbtPath;
import calcite.wire.NbtCodec.*;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Immutable staged data-path edits: publish through the existing storage owner
 * only on success. No change to file or rescue-journal ownership. */
final class StockStoragePath {
    private StockStoragePath() {}
    private record Step(String key,Integer index,boolean all) {}
    record Changed(Tag value,int count) {}
    static final class Failure extends RuntimeException {
        private static final long serialVersionUID=1L;
        final String key;
        final Tag value;
        final Integer index;
        private Failure(String key,Tag value,Integer index){super(key,null,false,false);this.key=key;this.value=value;this.index=index;}
    }
    private enum Edit {SET,REMOVE,INSERT,MERGE}
    private record Operation(Edit edit,List<Tag> sources,int index) {}

    static CompoundTag merge(CompoundTag base,CompoundTag add) {
        var fields=new LinkedHashMap<>(base.children());
        add.children().forEach((k,v)->fields.put(k,v instanceof CompoundTag b&&fields.get(k) instanceof CompoundTag a?merge(a,b):v));
        return new CompoundTag(fields);
    }

    // The existing command parser recognizes the full native path syntax.
    // This live evaluator admits names and ordinary []/[index] only; do
    // not approximate compound filters or match-root syntax.
    private static List<Step> path(String input) {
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
                int end=input.indexOf(']',i+1);if(end<0)throw new IllegalArgumentException("unclosed index");
                String n=input.substring(i+1,end);
                out.add(new Step(null,n.isEmpty()?null:Integer.valueOf(n),n.isEmpty()));i=end+1;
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
                    if(i==start)throw new IllegalArgumentException("unsupported matched path");
                    key=input.substring(start,i);
                }
                out.add(new Step(key,null,false));
            }
            if(out.size()>calcite.wire.NbtCodec.DEFAULT_LIMITS.depth())throw new IllegalArgumentException("path depth exceeds stock NBT budget");
        }
        return List.copyOf(out);
    }

    static List<Tag> find(Tag value,String text) {
        var out=new ArrayList<Tag>();
        find(value,path(text),0,out);
        return List.copyOf(out);
    }
    private static void find(Tag value,List<Step> path,int at,List<Tag> out) {
        if(at==path.size()){if(value!=null)out.add(value);return;}
        var step=path.get(at);
        if(step.key()!=null){
            if(value instanceof CompoundTag c)find(c.children().get(step.key()),path,at+1,out);
            return;
        }
        var values=elements(value);
        if(values==null)return;
        if(step.all())for(Tag v:values)find(v,path,at+1,out);
        else {int index=index(step.index(),values.size());if(index>=0)find(values.get(index),path,at+1,out);}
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
        return update(data,path(text),0,op);
    }

    private static Changed update(Tag current,List<Step> path,int at,Operation op) {
        if(at==path.size())return leaf(current,op);
        var step=path.get(at);
        if(current==null){
            if(op.edit()==Edit.REMOVE)return new Changed(null,0);
            current=step.key()!=null?new CompoundTag(Map.of()):new ListTag(0,List.of());
        }
        if(step.key()!=null){
            if(!(current instanceof CompoundTag compound))return new Changed(current,0);
            var changed=update(compound.children().get(step.key()),path,at+1,op);
            var fields=new LinkedHashMap<>(compound.children());
            if(changed.value()==null)fields.remove(step.key());
            else fields.put(step.key(),changed.value());
            return new Changed(new CompoundTag(fields),changed.count());
        }
        var values=elements(current);
        if(values==null)return new Changed(current,0);
        boolean array=!(current instanceof ListTag),last=at+1==path.size();
        if(values.isEmpty()&&step.all()&&op.edit()!=Edit.REMOVE) {
            if(array){
                if(last&&op.edit()==Edit.SET){
                    var number=asArrayNumber(current,op.sources().getLast());
                    if(number!=null)return new Changed(collection(current,List.of(number)),1);
                }
                // Native has special in-place count/failure behavior for
                // non-numeric and missing array entries. Do not mutate here.
                return new Changed(current,0);
            }
            // Native getOrCreateTag makes one suitable element for [] on a
            // previously empty list. For a last set, the element is the value.
            var changed=update(null,path,at+1,op);
            return changed.value()==null?new Changed(current,changed.count()):
                    new Changed(homogeneous(List.of(changed.value())),changed.count());
        }
        int only=step.all()?-1:index(step.index(),values.size());
        if(!step.all()&&only<0)return new Changed(current,0);
        var result=new ArrayList<Tag>(values.size());int count=0;
        for(int i=0;i<values.size();i++){
            Tag before=values.get(i);
            if(!step.all()&&i!=only){result.add(before);continue;}
            if(array&&last&&op.edit()==Edit.SET){
                Tag chosen=op.sources().getLast();
                Tag numeric=asArrayNumber(current,chosen);
                if(numeric==null){
                    // Do not expose native's unsaved partial array clear when
                    // an invalid all-elements assignment fails.
                    return new Changed(current,0);
                }
                if(!before.equals(chosen))count++;
                result.add(numeric);
                continue;
            }
            var changed=update(before,path,at+1,op);
            count+=changed.count();
            if(changed.value()!=null)result.add(changed.value());
        }
        return new Changed(collection(current,result),count);
    }

    private static Changed leaf(Tag current,Operation op){
        return switch(op.edit()){
            case SET -> {
                Tag v=op.sources().getLast();
                yield new Changed(v,Objects.equals(current,v)?0:1);
            }
            case REMOVE -> new Changed(null,current==null?0:1);
            case MERGE -> {
                var add=(CompoundTag)op.sources().getFirst();
                if(current==null)current=new CompoundTag(Map.of());
                if(!(current instanceof CompoundTag compound))throw failure("commands.data.modify.expected_object",current);
                var next=merge(compound,add);
                yield new Changed(next,next.equals(compound)?0:1);
            }
            case INSERT -> insert(current,op);
        };
    }

    private static Changed insert(Tag current,Operation op) {
        if(current==null)current=new ListTag(0,List.of());
        var values=elements(current);
        if(values==null)throw failure("commands.data.modify.expected_list",current);
        var result=new ArrayList<Tag>(values);
        long at=op.index()<0?(long)values.size()+op.index()+1:op.index();
        boolean list=current instanceof ListTag;int inserted=0;
        for(Tag value:op.sources()){
            Tag next=list?value:asArrayNumber(current,value);
            if(next==null)continue; // numeric arrays ignore non-numeric sources
            if(at<0||at>result.size())throw new Failure("commands.data.modify.invalid_index",null,(int)at);
            result.add((int)at++,next);inserted++;
        }
        return new Changed(collection(current,result),inserted==0?0:1);
    }

    private static Failure failure(String key,Tag value){return new Failure(key,value,null);}
    private static int index(int raw,int size) {
        long at=raw<0?(long)size+raw:raw;
        return at<0||at>=size?-1:(int)at;
    }
    private static List<Tag> elements(Tag value) {
        if(value instanceof ListTag list){
            // The current wire NBT represents heterogeneous lists with
            // single-empty-key wrappers. That logical codec isn't ported
            // in this owner; don't accidentally edit the wrapper structure.
            if(list.elementType()==10&&list.elements().stream().anyMatch(
                    v->v instanceof CompoundTag c&&c.children().size()==1&&c.children().containsKey("")))
                throw new IllegalArgumentException("unsupported heterogeneous list");
            return list.elements();
        }
        var out=new ArrayList<Tag>();
        if(value instanceof ByteArrayTag array)for(byte n:array.value())out.add(new ByteTag(n));
        else if(value instanceof IntArrayTag array)for(int n:array.value())out.add(new IntTag(n));
        else if(value instanceof LongArrayTag array)for(long n:array.value())out.add(new LongTag(n));
        else return null;
        return out;
    }
    private static ListTag homogeneous(List<Tag> values){
        int type=values.isEmpty()?0:values.getFirst().type();
        return new ListTag(type,values);
    }
    private static Tag collection(Tag old,List<Tag> values){
        if(old instanceof ListTag)return homogeneous(values);
        if(old instanceof ByteArrayTag){
            var out=new byte[values.size()];for(int i=0;i<out.length;i++)out[i]=((ByteTag)values.get(i)).value();
            return new ByteArrayTag(out);
        }
        if(old instanceof IntArrayTag){
            var out=new int[values.size()];for(int i=0;i<out.length;i++)out[i]=((IntTag)values.get(i)).value();
            return new IntArrayTag(out);
        }
        var out=new long[values.size()];for(int i=0;i<out.length;i++)out[i]=((LongTag)values.get(i)).value();
        return new LongArrayTag(out);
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
