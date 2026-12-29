package calcite.runtime;

import calcite.world.ChunkPos;
import java.util.*;

/** Direct native tick_again/in_chunk schedule and exact differential over
 * identity replacement, pending section moves, and repeated relisting. */
public final class ResidentTurnListIndexTest {
    private static final ChunkPos[] COLUMNS={new ChunkPos(-1,0),new ChunkPos(0,0),new ChunkPos(0,1),new ChunkPos(1,0)};
    private static final class Body{
        final int id;ChunkPos col;double y;
        Body(int id,ChunkPos col,double y){this.id=id;this.col=col;this.y=y;}
    }
    private static UUID id(int n){return new UUID(3053,n);}
    private static List<Body> snapshot(ResidentTurns<Body> turns,Map<UUID,Body> rows,List<ChunkPos> relisted){
        return turns.snapshot(rows,relisted,b->b.col,b->ResidentTurns.section(b.y));
    }
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static void nativeSchedule()throws Exception{
        var turns=new ResidentTurns<Body>();var rows=new LinkedHashMap<UUID,Body>();
        var expected=new ArrayList<List<Integer>>();
        try(var in=Objects.requireNonNull(ResidentTurnListIndexTest.class.getResourceAsStream("stock-resident-turn-list-source.tsv"))){
            for(var line:new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().toList()){
                var ns=Arrays.stream(line.split(" ")).map(Integer::parseInt).toList();
                eq(ns.getFirst(),expected.size());expected.add(ns.subList(1,ns.size()));
            }
        }
        for(int n=1;n<=12;n++)rows.put(id(n),new Body(n,COLUMNS[(n-1)%4],n%3==0?-8:n%3==1?20:35));
        eq(snapshot(turns,rows,List.of()).stream().map(b->b.id).toList(),expected.get(0));
        eq(snapshot(turns,rows,List.of(COLUMNS[0],COLUMNS[2])).stream().map(b->b.id).toList(),expected.get(1));
        rows.remove(id(2));rows.remove(id(6));rows.put(id(13),new Body(13,COLUMNS[0],20));rows.put(id(14),new Body(14,COLUMNS[1],-8));
        eq(snapshot(turns,rows,List.of()).stream().map(b->b.id).toList(),expected.get(2));
        rows.get(id(1)).y=17;rows.get(id(12)).col=COLUMNS[2];rows.get(id(12)).y=17;
        eq(snapshot(turns,rows,List.of(COLUMNS[0])).stream().map(b->b.id).toList(),expected.get(3));
        eq(snapshot(turns,rows,List.of(COLUMNS[1],COLUMNS[0],COLUMNS[1])).stream().map(b->b.id).toList(),expected.get(4));
        rows.entrySet().removeIf(e->!Set.of(3,7,11).contains(e.getValue().id));
        eq(snapshot(turns,rows,List.of(COLUMNS[3])).stream().map(b->b.id).toList(),expected.get(5));
    }
    // The former owner algorithm, kept only as a test oracle.
    private static final class Reference{
        record Section(ChunkPos column,int y){}
        record Placement(Body body,Section section){}
        final LinkedHashSet<UUID> order=new LinkedHashSet<>();
        final Map<UUID,Placement> placed=new HashMap<>();
        final Map<Section,LinkedHashSet<UUID>> occupants=new HashMap<>();
        void enter(UUID id,Body b,Section at){occupants.computeIfAbsent(at,ignored->new LinkedHashSet<>()).add(id);placed.put(id,new Placement(b,at));}
        void leave(UUID id,Section at){var group=occupants.get(at);group.remove(id);if(group.isEmpty())occupants.remove(at);}
        Section at(Body b){return new Section(b.col,ResidentTurns.section(b.y));}
        List<Body> snapshot(Map<UUID,Body> rows,List<ChunkPos> relisted){
            for(var it=placed.entrySet().iterator();it.hasNext();){
                var e=it.next();if(rows.get(e.getKey())!=e.getValue().body()){leave(e.getKey(),e.getValue().section());order.remove(e.getKey());it.remove();}
            }
            for(var id:order){var p=placed.get(id);var now=at(p.body());if(!now.equals(p.section())){leave(id,p.section());enter(id,p.body(),now);}}
            for(var e:rows.entrySet())if(!placed.containsKey(e.getKey())){order.add(e.getKey());enter(e.getKey(),e.getValue(),at(e.getValue()));}
            var moved=new HashMap<ChunkPos,TreeMap<Integer,LinkedHashSet<UUID>>>();
            for(var c:relisted)moved.put(c,new TreeMap<>());
            occupants.forEach((s,ids)->{var byY=moved.get(s.column());if(byY!=null)byY.put(s.y(),ids);});
            for(var c:relisted)for(var group:moved.get(c).values())for(var id:group){order.remove(id);order.add(id);}
            return order.stream().map(rows::get).toList();
        }
    }
    private static void differential(){
        var turns=new ResidentTurns<Body>();var legacy=new Reference();var rows=new LinkedHashMap<UUID,Body>();
        var random=new Random(1829);var cols=new ArrayList<ChunkPos>();for(int x=-3;x<=3;x++)for(int z=-2;z<=2;z++)cols.add(new ChunkPos(x,z));
        List<Body> oldCut=List.of(),expectedOld=List.of();long rowsChecked=0;
        for(int n=0;n<4096;n++){
            var relist=new ArrayList<ChunkPos>();
            if(n%13!=0){
                for(int k=0;k<4;k++){
                    int key=random.nextInt(192);UUID id=id(key);
                    switch(random.nextInt(4)){
                        case 0->rows.remove(id);
                        case 1->rows.put(id,new Body(key,cols.get(random.nextInt(cols.size())),(random.nextInt(40)-12)*16.+.25));
                        case 2,3->{var b=rows.get(id);if(b!=null){b.col=cols.get(random.nextInt(cols.size()));b.y=(random.nextInt(40)-12)*16.+.25;}}
                        default->throw new AssertionError();
                    }
                }
                for(int k=0;k<random.nextInt(5);k++){var col=cols.get(random.nextInt(cols.size()));relist.add(col);if(n%7==0)relist.add(col);}
            }
            var actual=snapshot(turns,rows,relist);var expected=legacy.snapshot(rows,relist);
            eq(actual,expected);eq(oldCut,expectedOld);eq(List.copyOf(rows.values()).size(),actual.size());
            rowsChecked+=actual.size();
            if(n%13==0&&n>0)eq(actual==oldCut,true); // exact immutable cut reuse on a genuinely unchanged turn
            oldCut=actual;expectedOld=expected;
        }
        eq(rowsChecked>250000,true);
        System.out.println("4096 differential turn cuts, "+rowsChecked+" identities in exact order; six direct native schedule stages");
    }
    public static void main(String...args)throws Exception{nativeSchedule();differential();}
}
