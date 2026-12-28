package calcite.plugin;

import java.io.IOException;
import java.nio.file.Path;
import java.util.*;
import java.util.function.BooleanSupplier;

/** Explicit local host query backend. Not a guest capability or a path-bearing plugin API. */
public interface PluginSqliteQueryEngine {
    sealed interface Value permits Null,Int,Real,Text,Blob {}
    record Null() implements Value {}
    record Int(long value) implements Value {}
    record Real(double value) implements Value {
        public Real {if(!Double.isFinite(value))throw new IllegalArgumentException("nonfinite SQL real");}
    }
    record Text(String value) implements Value {public Text{Objects.requireNonNull(value);}}
    record Blob(byte[] value) implements Value {
        public Blob{value=value.clone();}
        @Override public byte[] value(){return value.clone();}
        int length(){return value.length;}
    }
    record Result(List<String> columns,List<List<Value>> rows){
        public Result{columns=List.copyOf(columns);rows=rows.stream().map(List::copyOf).toList();}
    }
    /** Only PluginHost issues requests for one already owned physical plugin.sqlite. */
    final class Request {
        private final Path database;
        private final String statement;
        private final List<Value> params;
        private final int maxBytes;
        private final BooleanSupplier cancelled;
        Request(Path database,String statement,List<Value> params,int maxBytes,BooleanSupplier cancelled){
            this.database=database;this.statement=statement;this.params=List.copyOf(params);this.maxBytes=maxBytes;this.cancelled=cancelled;
        }
        public Path database(){return database;}
        public String statement(){return statement;}
        public List<Value> params(){return params;}
        public int maxBytes(){return maxBytes;}
        public BooleanSupplier cancelled(){return cancelled;}
    }
    Result query(Request request)throws IOException;
    /** Only the local SQL worker owns a session; callers never receive database connections. */
    interface Session extends AutoCloseable {
        Result query(Request request)throws IOException;
        @Override void close()throws IOException;
    }
    default Session openSession(Request first)throws IOException {
        return new Session(){
            public Result query(Request request)throws IOException{return PluginSqliteQueryEngine.this.query(request);}
            public void close(){}
        };
    }
}
