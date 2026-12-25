package calcite.runtime;

import java.util.ArrayList;
import java.util.List;

/** Key-order projection of native Scoreboard objectives/holders OpenHashMap(16, .5).
 * The stored objective/score state and its authority remain in the owner.
 * Only membership writes copy this projection, so a refused save can
 * retain the exact previous scan order. */
final class ObjectiveSuggestionNames {
    private static final int MIN=32; // expected 16 at load factor .5
    private String[] keys;
    private int size;
    private final int loadNumerator;

    private ObjectiveSuggestionNames(int loadNumerator) {keys=new String[MIN];this.loadNumerator=loadNumerator;}
    private ObjectiveSuggestionNames(ObjectiveSuggestionNames previous) {
        keys=previous.keys.clone();
        size=previous.size;loadNumerator=previous.loadNumerator;
    }
    static ObjectiveSuggestionNames from(Iterable<String> names) {
        var out=new ObjectiveSuggestionNames(2);
        for(String name:names)out.put(name);
        return out;
    }
    static ObjectiveSuggestionNames fromTeams(Iterable<String> names) {
        var out=new ObjectiveSuggestionNames(3);
        for(String name:names)out.put(name);
        return out;
    }
    private int maxFill(){return keys.length/4*loadNumerator;}
    ObjectiveSuggestionNames added(String name) {
        var next=new ObjectiveSuggestionNames(this);
        next.put(name);
        return next;
    }
    ObjectiveSuggestionNames removed(String name) {
        var next=new ObjectiveSuggestionNames(this);
        int at=next.find(name);
        if(at<0)throw new IllegalStateException("missing scoreboard order key");
        next.shift(at);
        next.size--;
        if(next.keys.length>MIN&&next.size<next.maxFill()/4)next.rehash(next.keys.length/2);
        return next;
    }
    boolean contains(String name){return find(name)>=0;}
    List<String> ascending() {
        var out=new ArrayList<String>(size);
        for(String key:keys)if(key!=null)out.add(key);
        return out;
    }
    List<String> names() {
        var out=new ArrayList<String>(size);
        for(int i=keys.length-1;i>=0;i--)if(keys[i]!=null)out.add(keys[i]);
        return out;
    }
    private static int hash(String name) {
        int h=name.hashCode()*0x9E3779B9;
        return h^(h>>>16);
    }
    private int find(String name) {
        int mask=keys.length-1,at=hash(name)&mask;
        while(keys[at]!=null){
            if(keys[at].equals(name))return at;
            at=(at+1)&mask;
        }
        return ~at;
    }
    private void put(String name) {
        int at=find(name);
        if(at>=0)return;
        keys[~at]=name;
        if(size++>=maxFill()){
            // Fit size+1 at the native map's .5 or .75 load factor.
            int required=Math.toIntExact(((long)(size+1)*4+loadNumerator-1)/loadNumerator);
            rehash(Math.max(MIN,Integer.highestOneBit(required-1)<<1));
        }
    }
    private void shift(int hole) {
        int mask=keys.length-1,at=hole;
        for(;;){
            int previous=at;
            String key;
            for(;;){
                at=(at+1)&mask;key=keys[at];
                if(key==null){keys[previous]=null;return;}
                int home=hash(key)&mask;
                if(previous<=at?previous>=home||home>at:previous>=home&&home>at)break;
            }
            keys[previous]=key;
        }
    }
    private void rehash(int capacity) {
        var next=new String[capacity];
        int mask=capacity-1;
        for(int i=keys.length-1;i>=0;i--)if(keys[i]!=null) {
            String key=keys[i];
            int at=hash(key)&mask;
            while(next[at]!=null)at=(at+1)&mask;
            next[at]=key;
        }
        keys=next;
    }
}
