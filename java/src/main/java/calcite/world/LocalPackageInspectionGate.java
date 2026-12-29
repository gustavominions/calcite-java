package calcite.world;

import java.io.IOException;

/** Local-only adaptation of native directory.limits.Inspections default worker
 * ceiling. Keeps the same local file's canonical declared extent until its
 * complete CRC, digest and typed metadata work returns or fails. Not a request,
 * account, transport, authentication or upload admission service. */
final class LocalPackageInspectionGate {
    static final int WORKERS=2;
    static final long RAW_PER_JOB=LocalDirectoryBundlePreflight.UPLOAD_MAX,RAW_TOTAL=RAW_PER_JOB*WORKERS;
    private int running,admitted;
    private long raw;
    record Snapshot(int running,int admitted,long raw){}
    synchronized Snapshot snapshot(){return new Snapshot(running,admitted,raw);}

    synchronized Lease start()throws IOException{
        if(running>=WORKERS)throw new IOException("local package inspection capacity busy");
        running++;return new Lease();
    }
    final class Lease implements AutoCloseable{
        private boolean closed,body;
        private long extent;
        private Lease(){}
        /** Only the actual preflight calls after canonical EOCD/central/local
         * layout and all declared sizes have been verified on the open file. */
        void admitDeclared(long bytes)throws IOException{
            synchronized(LocalPackageInspectionGate.this){
                if(closed||body)throw new IOException("local package layout receipt already used or retired");
                if(bytes<0||bytes>RAW_PER_JOB||bytes>RAW_TOTAL-raw)throw new IOException("local package declared extent exceeds inspection room");
                extent=bytes;raw+=extent;admitted++;body=true;
            }
        }
        @Override public void close(){
            synchronized(LocalPackageInspectionGate.this){
                if(closed)return;
                if(body){raw-=extent;admitted--;}
                running--;closed=true;
                if(running<0||admitted<0||raw<0)throw new AssertionError("local package inspection accounting");
            }
        }
    }
}
