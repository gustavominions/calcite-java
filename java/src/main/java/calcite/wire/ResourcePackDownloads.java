package calcite.wire;

import java.io.*;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.charset.*;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.locks.LockSupport;
import java.util.zip.ZipFile;
import java.util.zip.ZipException;

/** Explicit, content-addressed plugin pack downloads; request targets are never file paths. */
public final class ResourcePackDownloads implements AutoCloseable {
    public static final int MAX_HEAD=16384;
    /** D2661: maximum ZIP download supported by the stock 26.4.1 client. */
    public static final long MAX_PACK_BYTES=262_144_000L;
    private static final int MAX_PUBLISHED=128,MAX_INSPECTIONS=256;
    private static final long MAX_PUBLISHED_BYTES=1_073_741_824L;
    // Bounded local ZIP32 central directory inspection before opening a
    // ZipFile. A 250 MiB asset is streamed, never inflated or loaded into heap.
    private static final int ZIP_DIRECTORY_LIMIT=32<<20,ZIP_END_SEARCH=65535+22;
    static final long HEAD_NS=5_000_000_000L,STALL_NS=60_000_000_000L;
    private static final int PIECE=65536;
    private static final long RATE=80L<<20;
    private static final java.util.regex.Pattern HASH=java.util.regex.Pattern.compile("[a-f0-9]{40}");
    public enum Kind { ALL, PART, UNSATISFIABLE }
    /** Last byte is inclusive for a partial response. */
    public record Range(Kind kind,long first,long last) {
        private static final Range ALL=new Range(Kind.ALL,0,0),UNSAT=new Range(Kind.UNSATISFIABLE,0,0);
    }
    public static Range byteRange(String value,long size){
        if(size<0)throw new IllegalArgumentException("negative pack size");
        String v=value.strip();
        if(!v.regionMatches(true,0,"bytes=",0,6))return Range.ALL;
        String spec=v.substring(6).strip();
        int dash=spec.indexOf('-');
        if(dash<0||spec.indexOf(',')>=0)return Range.ALL;
        String a=spec.substring(0,dash).strip(),b=spec.substring(dash+1).strip();
        try{
            if(a.isEmpty()){
                long n=unsigned(b);
                if(n==0||size==0)return Range.UNSAT;
                return new Range(Kind.PART,Long.compareUnsigned(n,size)>=0?0:size-n,size-1);
            }
            long start=unsigned(a),end=b.isEmpty()?size:unsigned(b);
            if(!b.isEmpty()&&Long.compareUnsigned(end,start)<0)return Range.ALL;
            if(Long.compareUnsigned(start,size)>=0)return Range.UNSAT;
            return new Range(Kind.PART,start,Long.compareUnsigned(end,size-1)>=0?size-1:end);
        }catch(NumberFormatException bad){return Range.ALL;}
    }
    private static long unsigned(String v){
        if(v.isEmpty())throw new NumberFormatException("empty range");
        for(int i=0;i<v.length();i++)if(v.charAt(i)<'0'||v.charAt(i)>'9')throw new NumberFormatException("not unsigned");
        return Long.parseUnsignedLong(v);
    }
    private record Pack(Path path,String name,long size,BasicFileAttributes published,Path source,BasicFileAttributes sourcePin) {
        boolean copied(){return !path.equals(source);}
    }
    private final String path;
    // One instance is the existing explicit local publication owner. Named
    // slots count separately even when their ZIP hashes are identical.
    private final NavigableMap<String,CheckedPack> slots=new TreeMap<>();
    private final Map<String,Pack> packs=new HashMap<>();
    private long publishedBytes,inspectionBytes;
    private int inspections;
    private Path copyDirectory;
    private final Set<Path> ownedCopies=new HashSet<>(),retiringCopies=new HashSet<>();
    private final Map<Path,Integer> copyReaders=new HashMap<>();
    private final ScheduledExecutorService watcher=Executors.newSingleThreadScheduledExecutor(r->{
        var t=new Thread(r,"resource-pack-download-watch");t.setDaemon(true);return t;
    });
    private final Set<Socket> active=new HashSet<>();
    private long nextPiece;
    private boolean closed;

    public ResourcePackDownloads(String path){
        if(!path.startsWith("/")||!path.endsWith("/")||!path.matches("/[a-zA-Z0-9/._~-]*"))
            throw new IllegalArgumentException("invalid resource pack URL path");
        this.path=path;
    }
    /** Register only an owner-produced immutable ZIP, not a client path. Hashing is outside the accept loop. */
    public String publish(Path immutableZip,String fileName)throws IOException{
        var checked=inspect(immutableZip,fileName);commit(checked);return checked.hash();
    }
    record CheckedPack(String hash,Pack pack){}
    CheckedPack inspectPinned(Path zip,String expected)throws IOException{
        if(!HASH.matcher(expected).matches())throw new IllegalArgumentException("invalid pinned pack hash");
        return inspect(zip,"plugin-assets.zip",expected);
    }
    void verifyPublishedPin(String hash)throws IOException{
        final Pack before;
        synchronized(this){before=packs.get(hash);}
        if(before==null||!intact(before))throw new IOException("old pinned pack changed");
        var checked=inspect(before.source,before.name);
        synchronized(this){
            if(packs.get(hash)!=before||!hash.equals(checked.hash)||!same(before.sourcePin,checked.pack.published)||!intact(before))
                throw new IOException("old pinned pack changed during validation");
        }
    }
    /** Detached from the mutable input; retain only a catalog-owned copy. No network or guest path reaches this method. */
    synchronized void retainPublished(String hash,Path target)throws IOException{
        Pack pack=packs.get(hash);
        if(closed||pack==null||!pack.copied()||!ownedCopies.contains(pack.path)||!same(pack.published,attributes(pack.path)))
            throw new IOException("published pack copy unavailable");
        try{Files.createLink(target,pack.path);}
        catch(UnsupportedOperationException|FileSystemException noLink){
            // Both paths belong to already bounded private owners. No replacement, symlink traversal or mutable external input.
            if(!Files.notExists(target,LinkOption.NOFOLLOW_LINKS))throw new IOException("occupied local pack handoff",noLink);
            Files.copy(pack.path,target,LinkOption.NOFOLLOW_LINKS);
        }
    }
    synchronized boolean stillPublished(String hash)throws IOException{
        var pack=packs.get(hash);return pack!=null&&intact(pack);
    }
    /** The original digest-keyed owner remains a distinct compatibility slot.
     * Native named local publications share its bounded owner catalog. */
    synchronized void commit(CheckedPack checked)throws IOException{putSlot("@"+checked.hash(),checked);}
    private static String namedSlot(String name){
        if(name==null||!name.matches("[a-z0-9_.-]{1,64}"))throw new IllegalArgumentException("invalid local pack name");
        return name;
    }
    static String plainFileName(String asked,String name){
        namedSlot(name);String base=asked.toLowerCase(Locale.ROOT).endsWith(".zip")?asked.substring(0,asked.length()-4):asked;
        var out=new StringBuilder(96);boolean gap=false;
        for(byte raw:base.getBytes(StandardCharsets.UTF_8)){
            int b=raw&255;boolean kept=b>='a'&&b<='z'||b>='A'&&b<='Z'||b>='0'&&b<='9'||" ._-()+".indexOf(b)>=0;
            if(kept)out.append((char)b);else if(!gap)out.append('_');gap=!kept;
            if(out.length()>=96)break;
        }
        String shown=out.toString().trim();if(shown.startsWith("."))shown=shown.substring(1);
        return (shown.isEmpty()||shown.equals("_")?name:shown)+".zip";
    }
    String publishNamed(String name,Path zip,String fileName)throws IOException{
        var slot=namedSlot(name);var checked=inspect(zip,plainFileName(fileName,name));
        synchronized(this){putSlot(slot,checked);}return checked.hash();
    }
    synchronized boolean withdrawNamed(String name){return removeSlot(namedSlot(name));}
    /** Exact atomic asset-slot replacement/removal; old and new can never be
     * simultaneously visible as two offers. Only the already pinned owner calls this. */
    synchronized void replaceNamed(String name,String previousHash,CheckedPack next)throws IOException{
        var slot=namedSlot(name);var prior=slots.get(slot);
        if(!Objects.equals(previousHash,prior==null?null:prior.hash()))throw new IOException("stale local pack receipt");
        if(prior!=null&&!intact(prior.pack))throw new IOException("old pinned pack changed");
        if(next==null){if(closed)throw new IOException("pack downloads closed");removeSlot(slot);return;}
        putSlot(slot,next);
    }
    private void putSlot(String slot,CheckedPack checked)throws IOException{
        if(closed)throw new IOException("pack downloads closed");
        var pack=checked.pack();if(!intact(pack))throw new IOException("pack changed before publication");
        var prior=slots.get(slot);int count=slots.size()+(prior==null?1:0);
        long total=publishedBytes-(prior==null?0:prior.pack.size)+pack.size;
        if(count>MAX_PUBLISHED)throw new IOException("a local owner can have "+MAX_PUBLISHED+" packs published");
        if(total>MAX_PUBLISHED_BYTES)throw new IOException("a local owner's published packs can hold "+MAX_PUBLISHED_BYTES+" bytes together");
        slots.put(slot,checked);publishedBytes=total;rebuildHashes();if(prior!=null)discard(prior);
    }
    private boolean removeSlot(String slot){
        var old=slots.remove(slot);if(old==null)return false;publishedBytes-=old.pack.size;rebuildHashes();discard(old);return true;
    }
    private void rebuildHashes(){packs.clear();for(var entry:slots.values())packs.putIfAbsent(entry.hash,entry.pack);}
    private synchronized void reserveInspection(long bytes)throws IOException{
        if(closed)throw new IOException("pack downloads closed");
        if(inspections>=MAX_INSPECTIONS||bytes>MAX_PACK_BYTES-inspectionBytes)
            throw new IOException("local owner's packs waiting to be inspected hold over "+MAX_PACK_BYTES+" bytes or too many operations");
        inspections++;inspectionBytes+=bytes;
    }
    private synchronized void releaseInspection(long bytes){inspections--;inspectionBytes-=bytes;cleanupDirectory();}
    synchronized long waitingBytes(){return inspectionBytes;}
    private static boolean intact(Pack p)throws IOException{
        return same(p.published,attributes(p.path))&&(!p.copied()||same(p.sourcePin,attributes(p.source)));
    }
    private synchronized Path ownedPart()throws IOException{
        if(closed)throw new IOException("pack downloads closed");
        if(copyDirectory==null)copyDirectory=Files.createTempDirectory("calcite-pack-owner-");
        return Files.createTempFile(copyDirectory,"pack-",".part");
    }
    private synchronized void ownCopy(Path copy)throws IOException{
        if(closed)throw new IOException("pack downloads closed");ownedCopies.add(copy);
    }
    synchronized void discard(CheckedPack checked){
        if(checked==null||!checked.pack.copied()||!ownedCopies.contains(checked.pack.path))return;
        for(var slot:slots.values())if(slot.pack.path.equals(checked.pack.path))return;
        retiringCopies.add(checked.pack.path);cleanupCopy(checked.pack.path);
    }
    private void cleanupCopy(Path copy){
        if(!retiringCopies.contains(copy)||copyReaders.containsKey(copy))return;
        try{Files.deleteIfExists(copy);ownedCopies.remove(copy);retiringCopies.remove(copy);}
        catch(IOException failure){System.err.println("Local pack cache copy could not yet be retired.");}
        cleanupDirectory();
    }
    private void cleanupDirectory(){
        if(copyDirectory==null||!closed||inspections!=0||!ownedCopies.isEmpty())return;
        try{Files.deleteIfExists(copyDirectory);copyDirectory=null;}
        catch(IOException failure){System.err.println("Local pack cache directory could not yet be retired.");}
    }
    private synchronized void releaseCopy(Pack pack){
        if(!pack.copied())return;
        copyReaders.computeIfPresent(pack.path,(p,n)->n==1?null:n-1);cleanupCopy(pack.path);
    }
    private CheckedPack inspect(Path zip,String fileName)throws IOException{return inspect(zip,fileName,null);}
    /** The local pinned asset is copied once, on the same exact hash pass,
     * to a private owner-only temporary file. Nothing partial is published. */
    private CheckedPack inspect(Path immutableZip,String fileName,String expectedCopyHash)throws IOException{
        if(!fileName.matches("[A-Za-z0-9_ .()+-]+\\.zip")||fileName.length()>255)
            throw new IllegalArgumentException("invalid download filename");
        Path absolute=immutableZip.toAbsolutePath().normalize();var before=attributes(absolute);
        if(!before.isRegularFile())throw new IOException("pack is not a regular file");
        if(before.size()>MAX_PACK_BYTES)throw new IOException("pack is "+before.size()+" bytes, and the most is "+MAX_PACK_BYTES);
        reserveInspection(before.size());Path part=null,copy=null;boolean owned=false;
        try{
            final MessageDigest sha;
            try{sha=MessageDigest.getInstance("SHA-1");}catch(NoSuchAlgorithmException e){throw new AssertionError(e);}
            long count=0;
            try(var file=FileChannel.open(absolute,StandardOpenOption.READ,LinkOption.NOFOLLOW_LINKS)){
                validateZipDirectory(file,before.size());
                if(!same(before,attributes(absolute)))throw new IOException("pack changed before ZIP inspection");
                validatePackRoot(absolute);
                if(file.size()!=before.size()||!same(before,attributes(absolute)))throw new IOException("pack changed while inspecting ZIP");
                if(expectedCopyHash!=null)part=ownedPart();
                try(var output=part==null?null:FileChannel.open(part,StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS)){
                    var buffer=ByteBuffer.allocate(PIECE);
                    while(file.read(buffer)>0){
                        if(Thread.currentThread().isInterrupted())throw new InterruptedIOException("local pack inspection interrupted");
                        count+=buffer.position();if(count>MAX_PACK_BYTES)throw new IOException("pack grew beyond "+MAX_PACK_BYTES+" bytes while hashing");
                        buffer.flip();sha.update(buffer.array(),0,buffer.limit());
                        if(output!=null)while(buffer.hasRemaining())output.write(buffer);buffer.clear();
                    }
                    if(output!=null){if(output.size()!=count)throw new IOException("short local pack copy");output.force(false);}
                }
            }
            if(count!=before.size()||!same(before,attributes(absolute)))throw new IOException("pack changed while hashing");
            String hash=HexFormat.of().formatHex(sha.digest());
            if(expectedCopyHash==null)return new CheckedPack(hash,new Pack(absolute,fileName,count,before,absolute,before));
            if(!hash.equals(expectedCopyHash))throw new IOException("local plugin pack SHA-1 differs from pinned identity");
            copy=part.resolveSibling(part.getFileName().toString()+".zip");Files.move(part,copy,StandardCopyOption.ATOMIC_MOVE);part=null;
            var copied=attributes(copy);if(!copied.isRegularFile()||copied.size()!=count)throw new IOException("invalid complete local pack copy");
            ownCopy(copy);owned=true;return new CheckedPack(hash,new Pack(copy,fileName,count,copied,absolute,before));
        }finally{
            try{if(part!=null)Files.deleteIfExists(part);if(copy!=null&&!owned)Files.deleteIfExists(copy);}
            catch(IOException cleanup){System.err.println("Local unpublished pack cache cleanup deferred.");}
            finally{releaseInspection(before.size());}
        }
    }
    /** Verify the bounded ordinary ZIP32 directory extent on the same
     * open file later hashed. Multi-disk/ZIP64/oversized-directory prebuilt
     * variants are outside this local immutable pack admission. */
    private static void validateZipDirectory(FileChannel file,long size)throws IOException{
        if(size<22)throw new IOException("it isn't a zip a client can read");
        int length=(int)Math.min(size,ZIP_END_SEARCH);
        long offset=size-length;
        var tail=ByteBuffer.allocate(length).order(ByteOrder.LITTLE_ENDIAN);
        while(tail.hasRemaining()){
            int n=file.read(tail,offset+tail.position());
            if(n<=0)throw new IOException("truncated pack ZIP directory");
        }
        tail.flip();
        for(int at=length-22;at>=0;at--){
            if(tail.getInt(at)!=0x06054b50||at+22+Short.toUnsignedInt(tail.getShort(at+20))!=length)continue;
            int disk=Short.toUnsignedInt(tail.getShort(at+4)),directoryDisk=Short.toUnsignedInt(tail.getShort(at+6));
            int diskEntries=Short.toUnsignedInt(tail.getShort(at+8)),entries=Short.toUnsignedInt(tail.getShort(at+10));
            long bytes=Integer.toUnsignedLong(tail.getInt(at+12)),start=Integer.toUnsignedLong(tail.getInt(at+16));
            long end=offset+at;
            if(disk!=0||directoryDisk!=0||diskEntries!=entries||entries==0xffff||bytes>ZIP_DIRECTORY_LIMIT
                    ||start==0xffffffffL||bytes<46L*entries||start>end||bytes!=end-start)
                throw new IOException("unsupported or oversized pack ZIP directory");
            if(end>=20){
                var locator=zipBytes(4);readAt(file,locator,end-20);
                if(locator.getInt(0)==0x07064b50)throw new IOException("unsupported ZIP64 pack directory");
            }
            validateRootHeader(file,start,bytes,entries);
            return;
        }
        throw new IOException("it isn't a zip a client can read: missing end of directory");
    }
    private static final byte[] PACK_ROOT="pack.mcmeta".getBytes(StandardCharsets.US_ASCII);
    private static ByteBuffer zipBytes(int size){return ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN);}
    private static void readAt(FileChannel file,ByteBuffer buffer,long offset)throws IOException{
        buffer.clear();
        while(buffer.hasRemaining()){
            if(file.read(buffer,offset+buffer.position())<=0)throw new IOException("truncated pack zip header");
        }
        buffer.flip();
    }
    /** ZIP File's entry stream can defer even the local header check until
     * inflation. Verify the exact required root's local header and extent
     * directly on the owner descriptor, with only fixed-sized reads. */
    private static void validateRootHeader(FileChannel file,long start,long bytes,int entries)throws IOException{
        var header=zipBytes(46);var name=zipBytes(PACK_ROOT.length);var local=zipBytes(30);
        long at=start,end=start+bytes;boolean root=false;
        for(int i=0;i<entries;i++){
            if(end-at<46)throw new IOException("truncated pack zip directory");
            readAt(file,header,at);
            if(header.getInt(0)!=0x02014b50)throw new IOException("invalid pack zip directory entry");
            int length=Short.toUnsignedInt(header.getShort(28)),extra=Short.toUnsignedInt(header.getShort(30)),
                    comment=Short.toUnsignedInt(header.getShort(32));
            long next=at+46L+length+extra+comment;
            if(next>end)throw new IOException("truncated pack zip directory entry");
            if(length==PACK_ROOT.length){
                readAt(file,name,at+46);
                if(Arrays.equals(name.array(),PACK_ROOT)){
                    if(root)throw new IOException("ambiguous root pack.mcmeta");
                    root=true;
                    long where=Integer.toUnsignedLong(header.getInt(42)),packed=Integer.toUnsignedLong(header.getInt(20));
                    if(where>start-30||packed==0xffffffffL)throw new IOException("invalid pack zip root header");
                    readAt(file,local,where);
                    int localName=Short.toUnsignedInt(local.getShort(26)),localExtra=Short.toUnsignedInt(local.getShort(28));
                    if(local.getInt(0)!=0x04034b50||localName!=PACK_ROOT.length)
                        throw new IOException("invalid pack zip root header");
                    long payload=where+30L+localName+localExtra;
                    if(payload>start||packed>start-payload)throw new IOException("invalid pack zip root extent");
                    readAt(file,name,where+30);
                    if(!Arrays.equals(name.array(),PACK_ROOT))throw new IOException("mismatched pack zip root name");
                }
            }
            at=next;
        }
        if(at!=end)throw new IOException("inconsistent pack zip directory extent");
        if(!root)throw new IOException("there's no pack.mcmeta at the root of the pack");
    }
    private static void validatePackRoot(Path path)throws IOException{
        try(var zip=new ZipFile(path.toFile(),StandardCharsets.UTF_8)){
            var root=zip.getEntry("pack.mcmeta");
            if(root==null||!root.getName().equals("pack.mcmeta")||root.isDirectory())
                throw new IOException("there's no pack.mcmeta at the root of the pack");
            // Opening the local entry verifies its stored header is reachable;
            // no metadata interpretation, extraction or inflation.
            try(var ignored=zip.getInputStream(root)){
                if(ignored==null)throw new IOException("unavailable root pack.mcmeta");
            }
        }catch(ZipException|IllegalArgumentException malformed){throw new IOException("it isn't a zip a client can read",malformed);}
    }
    public synchronized boolean withdraw(String hash){return removeSlot("@"+hash);}
    private static BasicFileAttributes attributes(Path path)throws IOException{
        return Files.readAttributes(path,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
    }
    private static boolean same(BasicFileAttributes a,BasicFileAttributes b){
        return b.isRegularFile()&&a.size()==b.size()&&a.lastModifiedTime().equals(b.lastModifiedTime())
                &&Objects.equals(a.fileKey(),b.fileKey());
    }
    private record Request(String hash,boolean get,String range,int error) {
        static Request refusal(int code){return new Request(null,false,"",code);}
    }
    private String hashAt(String target,String prefix){
        if(!target.startsWith(prefix)||!target.endsWith(".zip")||target.length()!=prefix.length()+44)return null;
        String hash=target.substring(prefix.length(),prefix.length()+40);
        return HASH.matcher(hash).matches()?hash:null;
    }
    private static String utf8(byte[] bytes,int offset,int length)throws CharacterCodingException{
        return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes,offset,length)).toString();
    }
    private Request parse(byte[] data,int len){
        int end=0;while(end<len&&data[end]!=13)end++;
        if(end==len)return Request.refusal(400);
        final String line;
        try{line=utf8(data,0,end);}catch(CharacterCodingException e){return Request.refusal(400);}
        String[] fields=line.split(" ",-1);
        if(fields.length!=3||(!fields[2].equals("HTTP/1.1")&&!fields[2].equals("HTTP/1.0")))return Request.refusal(400);
        boolean get=fields[0].equals("GET");
        if(!get&&!fields[0].equals("HEAD"))return Request.refusal(405);
        String hash=hashAt(fields[1],path);if(hash==null)hash=hashAt(fields[1],"/");
        if(hash==null)return Request.refusal(404);
        return new Request(hash,get,get?rangeIn(data,end,len-end):"",0);
    }
    private static String rangeIn(byte[] data,int offset,int length){
        final String text;
        try{text=utf8(data,offset,length);}catch(CharacterCodingException e){return "";}
        String range=null;
        for(String line:text.split("\r\n",-1)){
            int colon=line.indexOf(':');if(colon<0)continue;
            String name=line.substring(0,colon).toLowerCase(Locale.ROOT);
            if(name.equals("if-range")||name.equals("range")&&range!=null)return "";
            if(name.equals("range"))range=line.substring(colon+1).strip();
        }
        return range==null?"":range;
    }
    private Request readHead(Socket socket,InputStream input,byte[] prefix,long deadline)throws IOException{
        byte[] head=new byte[MAX_HEAD];System.arraycopy(prefix,0,head,0,prefix.length);int len=prefix.length;
        while(len<MAX_HEAD){
            long left=deadline-System.nanoTime();if(left<=0)throw new java.net.SocketTimeoutException("pack request deadline");
            socket.setSoTimeout((int)Math.min(5000,Math.max(1,(left+999999L)/1_000_000L)));
            // Read a bounded batch, scanning only new possible terminators. Nothing after the head is used.
            int count=input.read(head,len,Math.min(4096,MAX_HEAD-len));
            if(count<0)throw new EOFException("truncated pack request");
            int old=len;len+=count;
            for(int i=Math.max(0,old-3);i+3<len;i++)
                if(head[i]==13&&head[i+1]==10&&head[i+2]==13&&head[i+3]==10)return parse(head,i+4);
        }
        return Request.refusal(431);
    }
    private static byte[] answer(Pack p,Range range){
        boolean part=range.kind()==Kind.PART;
        long length=part?range.last()-range.first()+1:p.size();
        String head="HTTP/1.1 "+(part?"206 Partial Content":"200 OK")+"\r\nContent-Type: application/zip\r\nContent-Length: "+length+"\r\n"+
                (part?"Content-Range: bytes "+range.first()+"-"+range.last()+"/"+p.size()+"\r\n":"")+
                "Accept-Ranges: bytes\r\nContent-Disposition: attachment; filename=\""+p.name()+"\"\r\nConnection: close\r\n\r\n";
        return head.getBytes(StandardCharsets.US_ASCII);
    }
    private static void refuse(OutputStream out,int code,long size)throws IOException{
        String reason=switch(code){
            case 400->"Bad Request";case 404->"Not Found";case 405->"Method Not Allowed";
            case 416->"Range Not Satisfiable";case 431->"Request Header Fields Too Large";default->"Service Unavailable";
        };
        String extra=switch(code){case 405->"Allow: GET, HEAD\r\n";case 416->"Content-Range: bytes */"+size+"\r\n";
            case 503->"Retry-After: 5\r\n";default->"";};
        out.write(("HTTP/1.1 "+code+" "+reason+"\r\n"+extra+"Content-Length: 0\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        out.flush();
    }
    private synchronized long reserve(int bytes){
        long now=System.nanoTime();
        if(nextPiece==0||nextPiece-now<0)nextPiece=now;
        long at=nextPiece;nextPiece+=(bytes*1_000_000_000L)/RATE;return at;
    }
    private static final class Progress{
        final long begun=System.nanoTime(); volatile long advanced=begun,gone;
        void add(long n){gone+=n;advanced=System.nanoTime();}
        boolean stalled(long now){
            long elapsed=now-begun;
            return now-advanced>STALL_NS||elapsed>STALL_NS&&gone/(elapsed/1_000_000_000L)<8192;
        }
    }
    void serve(Socket socket,InputStream input,byte[] prefix,long deadline)throws IOException{
        var request=readHead(socket,input,prefix,deadline);var out=socket.getOutputStream();
        if(request.error()!=0){refuse(out,request.error(),0);return;}
        Pack pack;
        synchronized(this){pack=closed?null:packs.get(request.hash());if(pack!=null&&pack.copied())copyReaders.merge(pack.path,1,Integer::sum);}
        if(pack==null){refuse(out,404,0);return;}
        try{servePack(socket,out,request,pack);}finally{releaseCopy(pack);}
    }
    private void servePack(Socket socket,OutputStream out,Request request,Pack pack)throws IOException{
        Range range=request.get()?byteRange(request.range(),pack.size()):Range.ALL;
        if(range.kind()==Kind.UNSATISFIABLE){refuse(out,416,pack.size());return;}
        if(!request.get()){out.write(answer(pack,Range.ALL));out.flush();return;}
        FileChannel file;
        try{
            if(!same(pack.published(),attributes(pack.path())))throw new IOException("published pack changed");
            file=FileChannel.open(pack.path(),StandardOpenOption.READ,LinkOption.NOFOLLOW_LINKS);
            try{
                if(file.size()!=pack.size()||!same(pack.published(),attributes(pack.path())))
                    throw new IOException("published pack replaced");
            }catch(IOException failure){file.close();throw failure;}
        }catch(IOException unavailable){refuse(out,503,0);return;}
        var progress=new Progress();
        ScheduledFuture<?> timeout;
        synchronized(this){
            if(closed){file.close();refuse(out,503,0);return;}
            active.add(socket);
            timeout=watcher.scheduleAtFixedRate(()->{
                if(progress.stalled(System.nanoTime()))try{socket.close();}catch(IOException ignored){}
            },1,1,TimeUnit.SECONDS);
        }
        try(file){
            out.write(answer(pack,range));
            long offset=range.kind()==Kind.PART?range.first():0,end=range.kind()==Kind.PART?range.last()+1:pack.size();
            var sink=Channels.newChannel(out);
            while(offset<end){
                int count=(int)Math.min(PIECE,end-offset);long at=reserve(count);
                long delay=at-System.nanoTime();
                while(delay>0){
                    LockSupport.parkNanos(delay);
                    if(socket.isClosed()||Thread.currentThread().isInterrupted())throw new IOException("pack stopped");
                    delay=at-System.nanoTime();
                }
                long sent=file.transferTo(offset,count,sink);
                if(sent<=0)throw new IOException("pack transfer stopped");
                offset+=sent;progress.add(sent);
            }
            out.flush();
        }finally{
            timeout.cancel(false);
            synchronized(this){active.remove(socket);}
        }
    }
    @Override public synchronized void close(){
        if(closed)return;closed=true;
        for(var socket:active)try{socket.close();}catch(IOException ignored){}
        active.clear();packs.clear();slots.clear();publishedBytes=0;watcher.shutdownNow();
        for(var copy:List.copyOf(ownedCopies)){retiringCopies.add(copy);cleanupCopy(copy);}cleanupDirectory();
    }
}
