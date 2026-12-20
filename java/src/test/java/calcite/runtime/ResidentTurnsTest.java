package calcite.runtime;

import calcite.world.ChunkPos;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class ResidentTurnsTest {
    private record Body(String name,ChunkPos chunk,double y){}

    public static void main(String[] args){
        var turns=new ResidentTurns<Body>();
        var first=new ChunkPos(-2,3);
        var second=new ChunkPos(-1,3);
        var incumbent=new ChunkPos(-1,4);
        var residents=new LinkedHashMap<UUID,Body>();
        residents.put(id(1),new Body("first-under",first,-8));
        residents.put(id(2),new Body("second-a",second,20));
        residents.put(id(3),new Body("first-over",first,30));
        residents.put(id(4),new Body("incumbent",incumbent,50));
        residents.put(id(5),new Body("second-b",second,18));
        var original=List.copyOf(residents.values());

        assert turns.snapshot(residents,List.of(),Body::chunk,body->ResidentTurns.section(body.y())).equals(original);
        assert names(turns,residents,List.of(second,first)).equals(
                List.of("incumbent","second-a","second-b","first-over","first-under"));
        assert List.copyOf(residents.values()).equals(original);
        assert names(turns,residents,List.of()).equals(
                List.of("incumbent","second-a","second-b","first-over","first-under"));

        residents.remove(id(2));
        residents.put(id(6),new Body("new-first",first,20));
        assert names(turns,residents,List.of()).equals(
                List.of("incumbent","second-b","first-over","first-under","new-first"));
        residents.put(id(4),new Body("reopened",incumbent,50));
        assert names(turns,residents,List.of()).equals(
                List.of("second-b","first-over","first-under","new-first","reopened"));
        System.out.println("Resident turns: re-listing appends by owner and section without mutating the resident index");
    }

    private static List<String> names(ResidentTurns<Body> turns,Map<UUID,Body> residents,List<ChunkPos> relisted){
        return turns.snapshot(residents,relisted,Body::chunk,body->ResidentTurns.section(body.y())).stream().map(Body::name).toList();
    }

    private static UUID id(int low){return new UUID(0,low);}
}
