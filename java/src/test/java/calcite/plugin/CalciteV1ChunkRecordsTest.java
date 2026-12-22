package calcite.plugin;

import calcite.world.ChunkPos;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static calcite.plugin.CalciteV1.*;

public final class CalciteV1ChunkRecordsTest {
    private static final String WORLD = "custom:test/sub", OTHER = "custom:test";
    private static final CalciteV1ChunkView.Location A = at(WORLD, -3, 12), B = at(WORLD, 12, -3),
            C = at(OTHER, -3, 12);
    private static final ContextToken GLOBAL = ContextToken.make(Scope.GLOBAL, false, 2, 0);
    private static final byte[] VALUE = {10,3,0,1,'n',0,0,0,5,0};

    private static CalciteV1ChunkView.Location at(String world, int x, int z) {
        return new CalciteV1ChunkView.Location(world, new ChunkPos(x,z));
    }
    private static long chunk(int index) { return Handle.make(4, index, 1).raw(); }
    private static void eq(int expected, int actual) {
        if (expected != actual) throw new AssertionError("expected " + expected + ", got " + actual);
    }
    private static final class Owners implements CalciteV1DataService.Owners {
        private final CalciteV1ChunkView.Directory directory;
        private final Set<CalciteV1ChunkView.Location> loaded = new java.util.HashSet<>(Set.of(A,B,C));
        private int reads;
        Owners(List<CalciteV1ChunkView.Location> order) { directory = new CalciteV1ChunkView.Directory(order); }
        public UUID player(long handle) { return null; }
        public String world(long handle) { return null; }
        public CalciteV1ChunkView.Location chunk(ContextToken token, long handle) {
            reads++;
            var location = directory.location(new Handle(handle));
            if (token.scope() == Scope.REGION.code() && !A.equals(location)) return null;
            return location != null && loaded.contains(location) ? location : null;
        }
    }

    private static int record(CalciteV1DataService.Loan loan, ContextToken token, int op, long handle, int life) {
        byte[] mem = new byte[32];
        mem[0] = 'v';
        if (op == 87) return loan.dispatch(op, token, mem, 3,handle,life,0,1);
        if (op == 86) System.arraycopy(VALUE,0,mem,1,VALUE.length);
        int status = loan.dispatch(op,token,mem,3,handle,life,0,1,1,VALUE.length);
        if (op == 85 && status > 0 && !Arrays.equals(VALUE,0,VALUE.length,mem,1,1+status))
            throw new AssertionError("wrong record bytes");
        return status;
    }

    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("chunk-records");
        try {
            var owners = new Owners(List.of(A,B,C));
            var inv = new Invocation(GLOBAL,1L<<4,1);
            try (var data = new CalciteV1DataService(root,owners)) {
                var load = new CalciteV1EndpointSession.Hooks((call, core) -> 0,(call,core) -> {
                    byte[] mem = new byte[32]; mem[0]='v'; System.arraycopy(VALUE,0,mem,1,VALUE.length);
                    for (long h : List.of(chunk(0),chunk(1),chunk(2))) for (int life=0;life<=1;life++)
                        eq(0,core.dispatch(86,call.token(),mem,3,h,life,0,1,1,VALUE.length));
                    return 0;
                },Optional.empty());
                var services = new CalciteV1EndpointSession.Services(new CalciteV1PermissionService(h -> null,null),
                        data,new CalciteV1GlobalTaskService(4));
                try (var session = new CalciteV1EndpointSession("keeper",1L<<4,1,
                        new CalciteV1EventRegistration.Binding(0,java.util.Map.of()),load,services)) {
                    eq(0,session.load().status());
                    eq(0,session.call(2,1,new byte[0]).status());
                    try (var loan = data.begin(inv,"keeper",new byte[0])) {
                        eq(VALUE.length,record(loan,GLOBAL,85,chunk(0),1));
                        eq(0,record(loan,GLOBAL,87,chunk(0),0));
                        eq(0,record(loan,GLOBAL,85,chunk(0),0));
                    }
                    try (var loan = data.begin(inv,"other",new byte[0])) {
                        eq(0,record(loan,GLOBAL,85,chunk(0),0));
                    }
                    data.forgetChunk(WORLD,-3,12);
                    owners.loaded.remove(A);
                    try (var loan = data.begin(inv,"keeper",new byte[0])) {
                        eq(-3,record(loan,GLOBAL,85,chunk(0),0));
                        eq(-3,record(loan,GLOBAL,86,chunk(0),1));
                        eq(-2,record(loan,GLOBAL,85,Handle.make(3,1,1).raw(),0));
                        eq(-3,record(loan,GLOBAL,85,Handle.make(4,0,2).raw(),0));
                    }
                    owners.loaded.add(A);
                    try (var loan = data.begin(inv,"keeper",new byte[0])) {
                        eq(VALUE.length,record(loan,GLOBAL,85,chunk(0),0));
                        eq(0,record(loan,GLOBAL,85,chunk(0),1));
                        eq(VALUE.length,record(loan,GLOBAL,85,chunk(1),1));
                    }
                    data.forgetWorld(WORLD);
                    try (var loan = data.begin(inv,"keeper",new byte[0])) {
                        eq(0,record(loan,GLOBAL,85,chunk(1),1));
                        eq(VALUE.length,record(loan,GLOBAL,85,chunk(2),1));
                        eq(0,record(loan,GLOBAL,87,chunk(1),0));
                        loan.finish(true);
                    }
                    var region = ContextToken.make(Scope.REGION,false,3,1);
                    try (var loan=data.begin(new Invocation(region,1L<<4,1),"keeper",new byte[0])) {
                        eq(VALUE.length,record(loan,region,85,chunk(0),0));
                        eq(-3,record(loan,region,85,chunk(2),0));
                        eq(STALE_CONTEXT,record(loan,GLOBAL,85,chunk(0),0));
                    }
                    int lookups=owners.reads;
                    try (var loan=data.begin(new Invocation(GLOBAL,0,1),"keeper",new byte[0])) {
                        eq(MISSING_CAPABILITY,record(loan,GLOBAL,85,chunk(0),0));
                        eq(MISSING_CAPABILITY,record(loan,GLOBAL,86,chunk(0),0));
                        eq(MISSING_CAPABILITY,record(loan,GLOBAL,87,chunk(0),0));
                    }
                    eq(lookups,owners.reads);
                }
            }
            // Reissue handles in a different order after reopening. Stored data follows the location.
            try (var data = new CalciteV1DataService(root,new Owners(List.of(B,C,A)));
                 var loan = data.begin(inv,"keeper",new byte[0])) {
                eq(0,record(loan,GLOBAL,85,chunk(0),0));
                eq(VALUE.length,record(loan,GLOBAL,85,chunk(1),0));
                eq(VALUE.length,record(loan,GLOBAL,85,chunk(2),0));
                eq(0,record(loan,GLOBAL,85,chunk(1),1));
            }
            System.out.println("chunk records: endpoint, unload, restart, capability and rollback passed");
        } finally {
            try (var files=Files.walk(root)) {
                for (var f:files.sorted(Comparator.reverseOrder()).toList()) Files.delete(f);
            }
        }
    }
}
