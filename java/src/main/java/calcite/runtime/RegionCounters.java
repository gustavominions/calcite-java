package calcite.runtime;

import java.util.*;

/** Single-owner or region-lent ID/seed/map counters from server/counters.calx (D52).
 * A share is mutable only by the actor to which it was lent. Return shares at a phase barrier. */
public final class RegionCounters {
    private RegionCounters(){}
    public static final int BLOCK=256;
    public static final long GOLDEN=0x9e3779b97f4a7c15L;
    static long mix(long z){z=(z^(z>>>30))*0xbf58476d1ce4e5b9L;z=(z^(z>>>27))*0x94d049bb133111ebL;return z^(z>>>31);}

    public static final class IdBlock {
        private boolean solo,idle,queued;
        private int next,end,queuedFrom,queuedEnd,over,step=1,overTaken,taken;
        public static IdBlock alone(int last){var b=new IdBlock();b.solo=true;b.next=last+1;b.end=Integer.MAX_VALUE;return b;}
        static IdBlock idle(){var b=new IdBlock();b.idle=true;return b;}
        public static IdBlock stride(int last,int slot,int width){
            if(slot<0||slot>=width)throw new IllegalArgumentException("bad stride slot");
            var b=new IdBlock();b.over=last+1+slot;b.step=width;return b;
        }
        public OptionalInt lastOnStride(){return overTaken==0?OptionalInt.empty():OptionalInt.of(over+step*(overTaken-1));}
        public OptionalInt last(){return solo?OptionalInt.of(next-1):OptionalInt.empty();}
        public int onHand(){return solo?Integer.MAX_VALUE:idle?0:end-next+(queued?queuedEnd-queuedFrom:0);}
        public int take(){
            if(idle)throw new IllegalStateException("idle actor may not draw an entity ID");
            taken++;if(solo)return next++;
            if(next>=end && queued){next=queuedFrom;end=queuedEnd;queued=false;}
            if(next<end)return next++;
            return over+step*overTaken++;
        }
    }
    public static final class EntityIds {
        private int last;
        public EntityIds(int last){this.last=last;}
        public int last(){return last;}
        /** Mutable list of live shares sorted by actor ID. soloIndex is -1 when shared. */
        public void rehand(List<IdBlock> live,List<IdBlock> retired,int soloIndex){
            if(soloIndex < -1 || soloIndex>=live.size())throw new IllegalArgumentException("bad solo index");
            int most=0,step=1;
            for(var shares:List.of(live,retired))for(var b:shares){
                if(b.solo)last=Math.max(last,b.next-1);
                else if(b.overTaken>0){most=Math.max(most,b.overTaken);step=b.step;}
            }
            last+=step*most;
            for(int k=0;k<live.size();k++){
                var b=live.get(k);int wanted=Math.max(BLOCK,b.taken*2);
                b.taken=0;b.overTaken=0;
                if(soloIndex!=-1){live.set(k,k==soloIndex?IdBlock.alone(last):IdBlock.idle());continue;}
                if(b.solo||b.idle){b=new IdBlock();live.set(k,b);}
                if(b.onHand()<wanted&&!b.queued){
                    int start=last+1;last+=wanted;
                    if(b.next>=b.end){b.next=start;b.end=last+1;}
                    else{b.queued=true;b.queuedFrom=start;b.queuedEnd=last+1;}
                }
                b.step=live.size();
            }
            if(soloIndex==-1)for(int k=0;k<live.size();k++)live.get(k).over=last+1+k;
        }
    }
    public static final class Seeds {
        private final Long base;private long next;private final boolean idle;
        public Seeds(Long base,long next){this(base,next,false);}
        private Seeds(Long base,long next,boolean idle){this.base=base;this.next=next;this.idle=idle;}
        public static Seeds idleWith(Long base){return new Seeds(base,0,true);}
        public long take(int id,long recordedNow){
            if(idle)throw new IllegalStateException("idle actor may not take a seed");
            if(base!=null)return mix(base^id);
            if(next==0)next=recordedNow+1;
            next+=GOLDEN;return mix(next);
        }
        public Seeds fork(long actor){return new Seeds(base,mix(next^(actor*GOLDEN)));}
        /** Native Seeds is lent by value; transfer an immutable state, not the mutable counter. */
        public record State(Long base,long next,boolean idle){}
        public State snapshot(){return new State(base,next,idle);}
        public static Seeds fromState(State state){return new Seeds(state.base,state.next,state.idle);}
    }
    public record Answer(long tag,int value){}
    public static final class Drawn {
        private boolean solo,idle;private int last;
        private final ArrayList<Long> asks=new ArrayList<>();
        private List<Answer> answers=List.of();
        public static Drawn alone(int last){var d=new Drawn();d.solo=true;d.last=last;return d;}
        public void read(int saved){if(!solo)throw new IllegalStateException("counter not held alone");last=saved;}
        public OptionalInt take(long tag){
            if(idle)throw new IllegalStateException("idle actor may not draw from shared counter");
            if(solo)return OptionalInt.of(++last);
            asks.add(tag);return OptionalInt.empty();
        }
        public List<Answer> answers(){return answers;}
    }
    public record Retired(long id,int heirIndex,Drawn share){}
    public static final class Counter {
        private int last;
        public Counter(int last){this.last=last;}
        public int last(){return last;}
        /** Live IDs and retired IDs are sorted and disjoint; IDs resolve async requests deterministically. */
        public void rehand(List<Drawn> live,List<Long> ids,List<Retired> gone,int soloIndex,boolean resetAnswers){
            if(ids.size()!=live.size()||soloIndex< -1||soloIndex>=live.size())throw new IllegalArgumentException("bad live shares");
            for(var d:live)if(d.solo)last=d.last;for(var r:gone)if(r.share.solo)last=r.share.last;
            var answers=new ArrayList<List<Answer>>();for(var d:live)answers.add(resetAnswers?new ArrayList<>():new ArrayList<>(d.answers));
            int i=0,g=0;
            while(i<live.size()||g<gone.size()){
                Drawn d;int target;
                if(g==gone.size()||i<live.size()&&ids.get(i)<gone.get(g).id){target=i;d=live.get(i++);}
                else{var r=gone.get(g++);target=r.heirIndex;d=r.share;}
                for(long tag:d.asks)answers.get(target).add(new Answer(tag,++last));
            }
            for(int k=0;k<live.size();k++){
                var d=new Drawn();d.solo=k==soloIndex;d.idle=soloIndex>=0&&!d.solo;d.last=last;d.answers=List.copyOf(answers.get(k));live.set(k,d);
            }
        }
    }
}
