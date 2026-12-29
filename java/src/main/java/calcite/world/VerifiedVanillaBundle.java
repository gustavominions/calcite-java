package calcite.world;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.zip.ZipInputStream;

/**
 * One boot's immutable, checksum-verified local stock archive.
 * No retained outer archive or network fallback. The explicit boot path
 * can keep verified local inner archives and disk-backed world-file places.
 * Each consumer gets an independent reader over the same authenticated bytes.
 */
public final class VerifiedVanillaBundle {
    private static final int OUTER_BYTES=64_187_408, INNER_LIMIT=32<<20, GSON_LIMIT=1<<20;
    private static final String OUTER_SHA="ca9ff6a1b27e603d4abb3660eb00884019675471f8cfe99a4f4659d2c79ffa96";
    private static final String SERVER="META-INF/versions/26.4.1/server-26.4.1.jar";
    private static final String INNER_SHA="806f583879ef42ce53b9f2bc27d4af5334168e1d1a6ce39112cfa5c9421aca5f";
    private static final String GSON="META-INF/libraries/com/google/code/gson/gson/2.15.0/gson-2.15.0.jar";
    private static final String GSON_SHA="96d3dd843dc2911de01cdabcd50064cb9e860353102a0a78c96fd833d396fc7d";
    private final byte[] server,gson;
    private final StockZipIndex index;
    private final StockZipIndex worldIndex;
    private final StockZipIndex.DiskRead disk;
    private final StockBootFiles bootCache;

    private VerifiedVanillaBundle(byte[] server,byte[] gson,boolean indexed)throws IOException {
        this(server,gson,indexed,false,null,null);
    }

    private VerifiedVanillaBundle(byte[] server,byte[] gson,boolean indexed,boolean boot,StockZipIndex.DiskRead disk,StockBootFiles bootCache)throws IOException {
        this.server=server;this.gson=gson;this.index=indexed?new StockZipIndex(server):null;
        this.worldIndex=boot?(index!=null?index:new StockZipIndex(server)):null;this.disk=disk;
        this.bootCache=boot&&disk!=null?bootCache:null;
    }

    /** The actual server boot obtains both the Zip readers and the world's
     * data lookup together from a single pinned acquisition. */
    public static VerifiedVanillaBundle openForBoot(Path supplied,Path cache)throws IOException{
        var kept=new StockBootFiles(cache);
        try{
            var cached=kept.read();
            if(cached!=null&&INNER_SHA.equals(sha(cached.server()))&&GSON_SHA.equals(sha(cached.gson()))){
                var bundle=new VerifiedVanillaBundle(cached.server(),cached.gson(),false,true,cached.disk(),kept);
                kept.saveLocations(bundle,cached.disk());
                System.out.println("Reading cached pinned vanilla data from "+cache);
                return bundle;
            }
        }catch(IOException invalid){/* Cache is optional; the pinned input is checked below. */}
        System.out.println("Reading the pinned vanilla data from "+supplied);
        var acquired=open(supplied);
        StockBootFiles.DiskView disk=null;
        try{disk=kept.keep(acquired.server,acquired.gson);}
        catch(IOException refused){System.err.println("Couldn't keep vanilla data in "+cache+": "+refused.getMessage());}
        var boot=new VerifiedVanillaBundle(acquired.server,acquired.gson,false,true,disk,kept);
        if(disk!=null)kept.saveLocations(boot,disk);
        return boot;
    }

    /** Actual boot worldgen/template readers use the data view, including when
     * the cache directory could not be created. */
    /** This archive belongs to a real held boot, not a detached reader. */
    public boolean hasBootCapture(){return worldIndex!=null;}
    public ZipInputStream worldEntries(){return worldIndex==null?serverEntries():worldIndex.cursor(disk);}
    java.util.List<String> worldFileNames()throws IOException{return worldIndex!=null?worldIndex.fileNames():new StockZipIndex(server).fileNames();}
    byte[] readWorldFile(String name,int limit)throws IOException{
        return worldIndex!=null?worldIndex.read(name,limit,disk):new StockZipIndex(server).read(name,limit);
    }
    byte[] bootLocations()throws IOException{
        return worldIndex!=null?worldIndex.locations(disk!=null):new byte[]{0};
    }

    public static VerifiedVanillaBundle open(Path supplied) throws IOException {
        return open(supplied,false);
    }

    /** Explicit source-parity candidate, not the default startup or a pack parser.
     * The current cold-factory A/B does not justify selecting it by default. */
    public static VerifiedVanillaBundle openIndexed(Path supplied)throws IOException {
        return open(supplied,true);
    }

    private static VerifiedVanillaBundle open(Path supplied,boolean indexed)throws IOException {
        if(!Files.isRegularFile(supplied)||Files.size(supplied)!=OUTER_BYTES)
            throw new IOException("SHA-256 verification requires the pinned official 26.4.1 bundle");
        byte[] outer=new byte[OUTER_BYTES];
        try(var input=Files.newInputStream(supplied)){
            if(input.readNBytes(outer,0,outer.length)!=outer.length||input.read()!=-1)
                throw new IOException("SHA-256 verification requires the pinned official 26.4.1 bundle");
        }
        if(!OUTER_SHA.equals(sha(outer)))
            throw new IOException("SHA-256 verification requires the pinned official 26.4.1 bundle");
        // Only the bytes authenticated above are interpreted. Never reopen the pathname.
        byte[] server=null,gson=null;
        if(indexed){
            StockZipIndex stock=new StockZipIndex(outer);
            server=stock.read(SERVER,INNER_LIMIT);gson=stock.read(GSON,GSON_LIMIT);
        }else try(var zip=new ZipInputStream(new ByteArrayInputStream(outer))){
            for(var e=zip.getNextEntry();e!=null;e=zip.getNextEntry()){
                if(e.getName().equals(SERVER))server=bounded(zip,INNER_LIMIT);
                else if(e.getName().equals(GSON))gson=bounded(zip,GSON_LIMIT);
                if(server!=null&&gson!=null)break;
            }
        }
        if(server==null||!INNER_SHA.equals(sha(server)))
            throw new IOException("nested server JAR differs from pinned bundle");
        if(gson==null||!GSON_SHA.equals(sha(gson)))
            throw new IOException("bundled Gson differs from pinned build");
        return new VerifiedVanillaBundle(server,gson,indexed);
    }

    public ZipInputStream serverEntries(){
        // A boot already paid to index these authenticated immutable bytes
        // for its world data view. Give independent catalog ZIP readers the
        // same in-memory places, not the disk-backed world file source, so
        // unread entries never require a deflate pass. A nonboot acquisition
        // still takes its existing default or explicit indexed path.
        var indexed=index!=null?index:worldIndex;
        return indexed==null?new ZipInputStream(new ByteArrayInputStream(server)):indexed.cursor();
    }

    java.util.Map<String,String> readBootLanguage(){return bootCache==null?null:bootCache.readLanguage();}
    void keepBootLanguage(java.util.Map<String,String> words){if(bootCache!=null)bootCache.keepLanguage(words);}

    byte[] gsonBytes(){return gson.clone();}

    private static byte[] bounded(InputStream input,int limit)throws IOException{
        byte[] bytes=input.readNBytes(limit+1);
        if(bytes.length>limit)throw new IOException("stock bundle member exceeds bound");
        return bytes;
    }

    private static String sha(byte[] bytes){
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}
        catch(NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}
    }
}
