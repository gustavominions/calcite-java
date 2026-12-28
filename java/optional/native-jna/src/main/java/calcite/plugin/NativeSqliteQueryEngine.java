package calcite.plugin;

import com.sun.jna.*;
import com.sun.jna.ptr.PointerByReference;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;

/** Explicit local read-only subset of native local_sql. The worker's CPU time, not scheduling
 * delay, enforces the short run limit; wall/cancellation have their own interrupt lane. */
public final class NativeSqliteQueryEngine implements PluginSqliteQueryEngine {
    private static final int OK=0,ROW=100,DONE=101,READONLY=1,NOFOLLOW=0x01000000;
    private static final long RUN_NS=500_000_000L,TAKE_NS=5_000_000_000L;
    private static final Pointer TRANSIENT=Pointer.createConstant(-1L);
    // SQLite authorizer action constants. Everything outside SELECT/ordinary table reads and
    // these scalar/aggregate functions is denied, including PRAGMA, ATTACH and extension calls.
    private static final Set<String> FUNCTIONS=Set.of("abs","avg","coalesce","count","glob","hex","ifnull",
            "instr","length","like","lower","ltrim","max","min","nullif","quote","replace","round","rtrim",
            "substr","substring","sum","total","trim","typeof","upper","unicode","zeroblob","char","printf");
    private interface Progress extends Callback {int invoke(Pointer opaque);}
    private interface Authorizer extends Callback {int invoke(Pointer opaque,int action,String a,String b,String database,String trigger);}
    private interface SQLite extends Library {
        int sqlite3_open_v2(String path,PointerByReference out,int flags,Pointer vfs);
        int sqlite3_close_v2(Pointer db);
        int sqlite3_busy_timeout(Pointer db,int ms);
        int sqlite3_limit(Pointer db,int kind,int value);
        int sqlite3_enable_load_extension(Pointer db,int on);
        int sqlite3_set_authorizer(Pointer db,Authorizer authorizer,Pointer opaque);
        void sqlite3_progress_handler(Pointer db,int operations,Progress progress,Pointer opaque);
        void sqlite3_interrupt(Pointer db);
        int sqlite3_prepare_v2(Pointer db,Pointer text,int bytes,PointerByReference stmt,PointerByReference tail);
        int sqlite3_stmt_readonly(Pointer stmt);
        int sqlite3_bind_parameter_count(Pointer stmt);
        int sqlite3_bind_null(Pointer stmt,int n);
        int sqlite3_bind_int64(Pointer stmt,int n,long value);
        int sqlite3_bind_double(Pointer stmt,int n,double value);
        int sqlite3_bind_text(Pointer stmt,int n,Pointer value,int length,Pointer destructor);
        int sqlite3_bind_blob(Pointer stmt,int n,Pointer value,int length,Pointer destructor);
        int sqlite3_step(Pointer stmt);
        int sqlite3_column_count(Pointer stmt);
        int sqlite3_column_type(Pointer stmt,int n);
        String sqlite3_column_name(Pointer stmt,int n);
        long sqlite3_column_int64(Pointer stmt,int n);
        double sqlite3_column_double(Pointer stmt,int n);
        Pointer sqlite3_column_text(Pointer stmt,int n);
        Pointer sqlite3_column_blob(Pointer stmt,int n);
        int sqlite3_column_bytes(Pointer stmt,int n);
        int sqlite3_finalize(Pointer stmt);
    }
    private final SQLite sql;
    private final Runnable beforeStep;
    public NativeSqliteQueryEngine()throws IOException{this(()->{});}
    /** Fixture-only scheduling delay, not a user-controlled limit. */
    NativeSqliteQueryEngine(Runnable beforeStep)throws IOException{
        this.beforeStep=Objects.requireNonNull(beforeStep);
        if(System.getProperty("os.name","").toLowerCase(Locale.ROOT).startsWith("windows"))
            throw new IOException("SQLite NOFOLLOW query is not enabled on Windows");
        try{sql=Native.load("sqlite3",SQLite.class,Map.of(Library.OPTION_STRING_ENCODING,"UTF-8"));}
        catch(LinkageError|RuntimeException unavailable){throw new IOException("local SQLite library unavailable",unavailable);}
    }
    private static void ok(int result,String operation)throws IOException{
        if(result!=OK)throw new IOException(operation+" (SQLite "+result+")");
    }
    private final class Budget implements AutoCloseable {
        private final Pointer db;
        private final Request request;
        private final long beganWall=System.nanoTime(),beganCpu=CalciteV1Core.currentThreadCpuNanos();
        private final AtomicReference<String> stopped=new AtomicReference<>();
        private final Object lifetime=new Object();
        private final Progress progress=opaque->reason(true)==null?0:1;
        private Thread watcher;
        private boolean active=true;
        Budget(Pointer db,Request request)throws IOException {
            this.db=db;this.request=request;
            if(beganCpu<0)throw new IOException("SQLite worker CPU clock unavailable");
            sql.sqlite3_progress_handler(db,1000,progress,null);
            watcher=Thread.ofVirtual().name("plugin-sql-watch").start(()->{
                for(;;){
                    synchronized(lifetime){
                        if(!active)return;
                        if(reason(false)!=null){sql.sqlite3_interrupt(db);return;}
                    }
                    try{Thread.sleep(10);}catch(InterruptedException end){return;}
                }
            });
        }
        String reason(boolean onWorker){
            String known=stopped.get();if(known!=null)return known;
            String next=null;
            if(request.cancelled().getAsBoolean()||onWorker&&Thread.currentThread().isInterrupted())next="plugin SQL cancelled";
            else if(System.nanoTime()-beganWall>=TAKE_NS)next="plugin SQL wall budget exceeded";
            else if(onWorker){
                long current=CalciteV1Core.currentThreadCpuNanos();
                if(current<beganCpu)next="SQLite worker CPU clock unavailable";
                else if(current-beganCpu>=RUN_NS)next="plugin SQL CPU budget exceeded";
            }
            if(next!=null)stopped.compareAndSet(null,next);
            return stopped.get();
        }
        void check()throws IOException{var why=reason(true);if(why!=null)throw new InterruptedIOException(why);}
        public void close(){
            synchronized(lifetime){active=false;}
            watcher.interrupt();
            sql.sqlite3_progress_handler(db,0,null,null);
        }
    }
    @Override public Result query(Request request)throws IOException {
        try(var session=openSession(request)){return session.query(request);}
    }
    @Override public Session openSession(Request request)throws IOException {
        Objects.requireNonNull(request);
        if(request.cancelled().getAsBoolean())throw new InterruptedIOException("plugin SQL cancelled");
        var ref=new PointerByReference();
        int opened=sql.sqlite3_open_v2(request.database().toAbsolutePath().toString(),ref,READONLY|NOFOLLOW,null);
        Pointer db=ref.getValue();
        if(opened!=OK){
            if(db!=null)sql.sqlite3_close_v2(db);
            throw new IOException("cannot open confined read-only SQLite database");
        }
        boolean accepted=false;
        try{
            ok(sql.sqlite3_busy_timeout(db,100),"SQLite busy limit");
            sql.sqlite3_limit(db,0,16_777_216);sql.sqlite3_limit(db,1,1_048_576);
            sql.sqlite3_limit(db,2,256);sql.sqlite3_limit(db,5,100_000);sql.sqlite3_limit(db,9,1024);
            ok(sql.sqlite3_enable_load_extension(db,0),"disable SQLite extensions");
            var session=new Connection(db,request.database());accepted=true;return session;
        }finally{if(!accepted)sql.sqlite3_close_v2(db);}
    }
    private final class Connection implements Session {
        private final Pointer db;
        private final java.nio.file.Path path;
        private final Thread owner=Thread.currentThread();
        private boolean closed;
        Connection(Pointer db,java.nio.file.Path path){this.db=db;this.path=path;}
        private void owner()throws IOException{
            if(owner!=Thread.currentThread()||closed)throw new IOException("invalid local SQLite worker owner");
        }
        @Override public Result query(Request request)throws IOException{
            owner();
            if(!path.equals(request.database()))throw new IOException("plugin SQL connection owner changed");
            if(request.cancelled().getAsBoolean())throw new InterruptedIOException("plugin SQL cancelled");
            try(var budget=new Budget(db,request)){
                var tables=ordinaryTables(db,budget);
                Authorizer authorizer=(opaque,action,a,b,database,trigger)->switch(action){
                    case 21,33->0; // SELECT, RECURSIVE
                    case 20->("main".equals(database)||database==null&&(b==null||b.isEmpty()))&&tables.contains(a)?0:1;
                    case 31->b!=null&&FUNCTIONS.contains(b.toLowerCase(Locale.ROOT))?0:1;
                    default->1;
                };
                ok(sql.sqlite3_set_authorizer(db,authorizer,null),"SQLite read-only authorizer");
                try{return read(db,request,budget);}
                finally{sql.sqlite3_set_authorizer(db,null,null);java.lang.ref.Reference.reachabilityFence(authorizer);}
            }
        }
        @Override public void close()throws IOException{owner();closed=true;ok(sql.sqlite3_close_v2(db),"close SQLite worker connection");}
    }
    /** Ordinary physical tables only. Virtual/shadow tables and attached databases are never lent. */
    private Set<String> ordinaryTables(Pointer db,Budget budget)throws IOException{
        var out=new HashSet<String>();
        try(var statement=prepare(db,"PRAGMA table_list",budget)){
            for(;;){
                budget.check();int rc=sql.sqlite3_step(statement.ptr);budget.check();
                if(rc==DONE)break;
                if(rc!=ROW)throw new IOException("cannot inspect local SQLite table owner ("+rc+")");
                String schema=string(statement.ptr,0,128),name=string(statement.ptr,1,256),type=string(statement.ptr,2,64);
                if("main".equals(schema)&&"table".equals(type))out.add(name);
                if(out.size()>4096)throw new IOException("too many local SQLite tables");
            }
        }
        return out;
    }
    private Result read(Pointer db,Request request,Budget budget)throws IOException{
        try(var statement=prepare(db,request.statement(),budget)){
            Pointer s=statement.ptr;
            if(sql.sqlite3_stmt_readonly(s)!=1)throw new IOException("local SQLite query is not read-only");
            if(sql.sqlite3_bind_parameter_count(s)!=request.params().size())throw new IOException("wrong SQL parameter count");
            for(int n=0;n<request.params().size();n++)bind(s,n+1,request.params().get(n));
            int cols=sql.sqlite3_column_count(s);
            if(cols<1||cols>256)throw new IOException("expected one result-producing SQL statement");
            int remaining=charge(request.maxBytes(),64),cells=0;
            var columns=new ArrayList<String>(cols);
            beforeStep.run();budget.check();
            var rows=new ArrayList<List<Value>>();
            for(;;){
                int rc=sql.sqlite3_step(s);budget.check();
                if(rc!=ROW&&rc!=DONE)throw new IOException("local SQLite query failed ("+rc+")");
                // SQLite can recompile SELECT * on the first step after a schema change.
                int count=sql.sqlite3_column_count(s);
                if(count<1||count>256)throw new IOException("invalid local SQLite result shape");
                if(columns.isEmpty()){
                    for(int n=0;n<count;n++){
                        String name=sql.sqlite3_column_name(s,n);if(name==null)throw new IOException("missing SQL result column");
                        columns.add(name);
                    }
                }else if(count!=columns.size())throw new IOException("local SQLite result shape changed during read");
                if(rc==DONE)break;
                cells+=count;if(cells>65536)throw new IOException("local SQLite result cell limit");
                remaining=charge(remaining,5+20*count);
                var row=new ArrayList<Value>(count);
                for(int n=0;n<count;n++){
                    switch(sql.sqlite3_column_type(s,n)){
                        case 1->row.add(new Int(sql.sqlite3_column_int64(s,n)));
                        case 2->row.add(new Real(sql.sqlite3_column_double(s,n)));
                        case 3,4->{
                            boolean text=sql.sqlite3_column_type(s,n)==3;
                            Pointer bytes=text?sql.sqlite3_column_text(s,n):sql.sqlite3_column_blob(s,n);
                            int length=sql.sqlite3_column_bytes(s,n);
                            // Native checks raw/UTF8 first before MUTF8, and malformed UTF8
                            // returns empty text without charging a fabricated replacement string.
                            if(length<0||length>remaining)throw new IOException("local SQLite result byte limit");
                            byte[] raw=length==0?new byte[0]:Objects.requireNonNull(bytes).getByteArray(0,length);
                            if(text){
                                String value;
                                try{value=decode(raw);}catch(CharacterCodingException malformed){row.add(new Text(""));continue;}
                                int size=modifiedUtf8Length(value);
                                if(size>65535)throw new IOException("SQL text too long for NBT");
                                remaining=charge(remaining,size);row.add(new Text(value));
                            }else{remaining=charge(remaining,length);row.add(new Blob(raw));}
                        }
                        case 5->row.add(new Null());
                        default->throw new IOException("unknown SQLite result type");
                    }
                }
                rows.add(List.copyOf(row));
            }
            return new Result(columns,rows);
        }
    }
    private void bind(Pointer s,int n,Value value)throws IOException{
        int rc;
        if(value instanceof Null)rc=sql.sqlite3_bind_null(s,n);
        else if(value instanceof Int i)rc=sql.sqlite3_bind_int64(s,n,i.value());
        else if(value instanceof Real f)rc=sql.sqlite3_bind_double(s,n,f.value());
        else {
            byte[] raw=value instanceof Text t?t.value().getBytes(StandardCharsets.UTF_8):((Blob)value).value();
            try(var memory=new Memory(Math.max(1,raw.length))){
                memory.write(0,raw,0,raw.length);
                rc=value instanceof Text?sql.sqlite3_bind_text(s,n,memory,raw.length,TRANSIENT):
                        sql.sqlite3_bind_blob(s,n,memory,raw.length,TRANSIENT);
            }
        }
        ok(rc,"bind SQLite parameter");
    }
    private Statement prepare(Pointer db,String text,Budget budget)throws IOException{
        byte[] utf=text.getBytes(StandardCharsets.UTF_8);
        try(var memory=new Memory(utf.length+1L)){
            memory.write(0,utf,0,utf.length);memory.setByte(utf.length,(byte)0);
            var stmt=new PointerByReference();var tail=new PointerByReference();
            int rc=sql.sqlite3_prepare_v2(db,memory,utf.length+1,stmt,tail);
            Pointer ptr=stmt.getValue();
            try{
                budget.check();
                if(rc!=OK||ptr==null)throw new IOException("SQLite statement refused ("+rc+")");
                long end=Pointer.nativeValue(tail.getValue())-Pointer.nativeValue(memory);
                if(end<0||end>utf.length)throw new IOException("invalid SQLite statement tail");
                for(int i=(int)end;i<utf.length;i++){
                    int b=Byte.toUnsignedInt(utf[i]);if(b!=' '&&(b<9||b>13))throw new IOException("expected one SQL statement");
                }
                var result=new Statement(ptr);ptr=null;return result;
            }finally{if(ptr!=null)sql.sqlite3_finalize(ptr);}
        }
    }
    private final class Statement implements AutoCloseable{
        final Pointer ptr;Statement(Pointer ptr){this.ptr=ptr;}
        public void close(){sql.sqlite3_finalize(ptr);}
    }
    private String string(Pointer s,int n,int max)throws IOException{
        var p=sql.sqlite3_column_text(s,n);int bytes=sql.sqlite3_column_bytes(s,n);
        if(bytes<0||bytes>max||p==null)throw new IOException("invalid SQLite table metadata");
        return decode(p.getByteArray(0,bytes));
    }
    private static String decode(byte[] bytes)throws CharacterCodingException{
        return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
    }
    private static int modifiedUtf8Length(String value){
        int size=0;
        for(int i=0;i<value.length();i++){
            char c=value.charAt(i);size+=c>=1&&c<=127?1:c<=2047?2:3;
        }
        return size;
    }
    private static int charge(int remaining,int bytes)throws IOException{
        if(bytes<0||bytes>remaining)throw new IOException("local SQLite result byte limit");
        return remaining-bytes;
    }
}
