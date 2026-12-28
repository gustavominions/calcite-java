package calcite.runtime;

import java.util.HashMap;
import java.util.UUID;

/** Native #1787 Scoreboard.come/leave: count distinct occupied holder names
 * (including UUID aliases) and stamp each admission/retirement of such a name.
 * Only the actual scoreboard owner publishes staged membership deltas. */
final class StockScoreboardUuidIndex {
    record Change(UUID id,boolean entered){}
    private final HashMap<UUID,Integer> names=new HashMap<>();
    private long stamp;
    // The native UUID parser accepts five unsigned hexadecimal groups, an
    // optional '+', shortened groups and Character.digit; each group is
    // masked to its output field, with no canonicalization of the holder name.
    static UUID parse(String name){
        if(name.length()>36||name.indexOf('-')<0)return null;
        long hi=0,lo=0,value=0;int group=0,digits=0;
        for(int at=0;at<=name.length();at++){
            char c=at==name.length()?'-':name.charAt(at);
            if(c=='-'){
                if(digits==0||group>=5)return null;
                switch(group){
                    case 0->hi=(value&0xffffffffL)<<32;
                    case 1->hi|=(value&0xffffL)<<16;
                    case 2->hi|=value&0xffffL;
                    case 3->lo=(value&0xffffL)<<48;
                    case 4->lo|=value&0xffffffffffffL;
                }
                group++;value=0;digits=0;continue;
            }
            if(c=='+'&&(at==0||name.charAt(at-1)=='-'))continue;
            int digit=Character.digit(c,16);
            if(digit<0||value>0x7ffffffffffffffL)return null;
            value=value*16+digit;digits++;
        }
        return group==5?new UUID(hi,lo):null;
    }
    void apply(Change change){
        UUID id=change.id();
        if(change.entered())names.merge(id,1,Integer::sum);
        else {
            int n=names.getOrDefault(id,0);
            if(n<1)throw new IllegalStateException("unowned scoreboard UUID retirement");
            if(n==1)names.remove(id);else names.put(id,n-1);
        }
        stamp++;
    }
    boolean has(UUID id){return names.containsKey(id);}
    int count(UUID id){return names.getOrDefault(id,0);}
    long stamp(){return stamp;}
}
