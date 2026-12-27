package calcite.world;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.AbstractMap;
import java.util.AbstractSet;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Collection;
import java.util.Iterator;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * CAL-1819 native Texts: immutable, alternating key/translation UTF-8
 * bytes and their ends in unsigned UTF-8 key order. Only the already
 * normalized verified stock archive owner can construct this map.
 */
public final class PackedStockLanguage extends AbstractMap<String,String> {
    private record Pair(byte[] key,byte[] text){}
    private final byte[] texts;
    private final int[] ends;
    private final boolean asciiKeys;
    private final Set<Entry<String,String>> entries;
    private final Set<String> keys;
    private final Collection<String> values;

    private PackedStockLanguage(byte[] texts,int[] ends,boolean asciiKeys){
        this.texts=texts;this.ends=ends;this.asciiKeys=asciiKeys;
        entries=Collections.unmodifiableSet(new Entries());
        keys=Collections.unmodifiableSet(super.keySet());
        values=Collections.unmodifiableCollection(super.values());
    }
    static PackedStockLanguage ofVerified(Map<String,String> normalized)throws IOException{
        var pairs=new ArrayList<Pair>(normalized.size());
        int length=0;boolean ascii=true;
        for(var row:normalized.entrySet()){
            byte[] key=utf8(Objects.requireNonNull(row.getKey())),text=utf8(Objects.requireNonNull(row.getValue()));
            for(byte b:key)if(b<0){ascii=false;break;}
            length=Math.addExact(length,Math.addExact(key.length,text.length));
            pairs.add(new Pair(key,text));
        }
        pairs.sort((a,b)->Arrays.compareUnsigned(a.key,b.key));
        var ends=new int[Math.multiplyExact(pairs.size(),2)];
        var bytes=new byte[length];int at=0,n=0;
        for(var pair:pairs){
            System.arraycopy(pair.key,0,bytes,at,pair.key.length);at+=pair.key.length;ends[n++]=at;
            System.arraycopy(pair.text,0,bytes,at,pair.text.length);at+=pair.text.length;ends[n++]=at;
        }
        return new PackedStockLanguage(bytes,ends,ascii);
    }
    private static byte[] utf8(String s)throws IOException{
        if(!validUtf16(s))throw new IOException("invalid verified stock language UTF-16");
        return s.getBytes(StandardCharsets.UTF_8);
    }
    private static boolean validUtf16(String s){
        for(int n=0;n<s.length();n++){
            char c=s.charAt(n);
            if(Character.isHighSurrogate(c)){
                if(++n==s.length()||!Character.isLowSurrogate(s.charAt(n)))return false;
            }else if(Character.isLowSurrogate(c))return false;
        }
        return true;
    }

    /** Existing read-only consumers may retain this exact immutable owner.
     * Every other caller's map still passes through its original defensive copy. */
    public static Map<String,String> retain(Map<String,String> input){
        return input instanceof PackedStockLanguage packed?packed:Map.copyOf(input);
    }

    @Override public int size(){return ends.length/2;}
    private int start(int piece){return piece==0?0:ends[piece-1];}
    private String piece(int index){int start=start(index);return new String(texts,start,ends[index]-start,StandardCharsets.UTF_8);}
    private int find(Object key){
        Objects.requireNonNull(key);
        if(!(key instanceof String query))return -1;
        int lo=0,hi=size();
        if(asciiKeys){
            // All pinned stock keys are ASCII. No transitory UTF-8 key
            // allocation on the ordinary exact binary-search path.
            for(int i=0;i<query.length();i++)if(query.charAt(i)>127)return -1;
            while(lo<hi){
                int mid=(lo+hi)>>>1,from=start(mid*2),end=ends[mid*2],n=end-from;
                int i=0,limit=Math.min(n,query.length());
                while(i<limit&&(texts[from+i]&255)==query.charAt(i))i++;
                if(i==n&&i==query.length())return mid;
                if(i==n||i<query.length()&&(texts[from+i]&255)<query.charAt(i))lo=mid+1;else hi=mid;
            }
        }else{
            if(!validUtf16(query))return -1;
            byte[] given=query.getBytes(StandardCharsets.UTF_8);
            while(lo<hi){
                int mid=(lo+hi)>>>1;
                int order=Arrays.compareUnsigned(texts,start(mid*2),ends[mid*2],given,0,given.length);
                if(order==0)return mid;
                if(order<0)lo=mid+1;else hi=mid;
            }
        }
        return -1;
    }
    @Override public boolean containsKey(Object key){return find(key)>=0;}
    @Override public String get(Object key){int index=find(key);return index<0?null:piece(index*2+1);}
    @Override public Set<Entry<String,String>> entrySet(){return entries;}
    @Override public Set<String> keySet(){return keys;}
    @Override public Collection<String> values(){return values;}
    @Override public boolean containsValue(Object value){
        Objects.requireNonNull(value);
        if(!(value instanceof String query))return false;
        for(int i=0;i<size();i++)if(piece(i*2+1).equals(query))return true;
        return false;
    }
    @Override public void forEach(BiConsumer<? super String,? super String> action){
        Objects.requireNonNull(action);
        for(int i=0;i<size();i++)action.accept(piece(i*2),piece(i*2+1));
    }
    private final class Entries extends AbstractSet<Entry<String,String>> {
        @Override public int size(){return PackedStockLanguage.this.size();}
        @Override public Iterator<Entry<String,String>> iterator(){
            return new Iterator<>(){
                private int next;
                @Override public boolean hasNext(){return next<size();}
                @Override public Entry<String,String> next(){
                    if(!hasNext())throw new NoSuchElementException();
                    int i=next++*2;
                    return Map.entry(piece(i),piece(i+1));
                }
            };
        }
        @Override public boolean contains(Object o){
            if(!(o instanceof Entry<?,?> row)||row.getKey()==null)return false;
            String found=get(row.getKey());
            return found!=null&&found.equals(row.getValue());
        }
    }

    private static UnsupportedOperationException immutable(){return new UnsupportedOperationException("immutable stock language");}
    @Override public String put(String key,String value){throw immutable();}
    @Override public String remove(Object key){throw immutable();}
    @Override public void putAll(Map<? extends String,? extends String> m){throw immutable();}
    @Override public void clear(){throw immutable();}
    @Override public String putIfAbsent(String key,String value){throw immutable();}
    @Override public boolean remove(Object key,Object value){throw immutable();}
    @Override public boolean replace(String key,String oldValue,String newValue){throw immutable();}
    @Override public String replace(String key,String value){throw immutable();}
    @Override public void replaceAll(BiFunction<? super String,? super String,? extends String> f){throw immutable();}
    @Override public String computeIfAbsent(String key,Function<? super String,? extends String> f){throw immutable();}
    @Override public String computeIfPresent(String key,BiFunction<? super String,? super String,? extends String> f){throw immutable();}
    @Override public String compute(String key,BiFunction<? super String,? super String,? extends String> f){throw immutable();}
    @Override public String merge(String key,String value,BiFunction<? super String,? super String,? extends String> f){throw immutable();}

    // The two native to_bytes parts, for independent source-format witnesses.
    // No on-disk cache writer/reader or exposed mutable backing.
    byte[] textBytes(){return texts.clone();}
    byte[] littleEndianEnds(){
        var bytes=ByteBuffer.allocate(ends.length*Integer.BYTES).order(ByteOrder.LITTLE_ENDIAN);
        for(int end:ends)bytes.putInt(end);return bytes.array();
    }
}
