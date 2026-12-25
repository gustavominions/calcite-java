package calcite.wire;

import java.io.*;
import java.net.Socket;
import java.nio.ByteBuffer;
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

/** Explicit, content-addressed plugin pack downloads; request targets are never file paths. */
public final class ResourcePackDownloads implements AutoCloseable {
    public static final int MAX_HEAD=16384;
    /** D2661: maximum ZIP download supported by the stock 26.4.1 client. */
    public static final long MAX_PACK_BYTES=262_144_000L;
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
    private record Pack(Path path,String name,long size,BasicFileAttributes published) {}
    private final String path;
    private final Map<String,Pack> packs=new HashMap<>();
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
        if(!fileName.matches("[A-Za-z0-9_ .-]+\\.zip")||fileName.length()>255)
            throw new IllegalArgumentException("invalid download filename");
        Path absolute=immutableZip.toAbsolutePath().normalize();
        var before=attributes(absolute);
        if(!before.isRegularFile())throw new IOException("pack is not a regular file");
        if(before.size()>MAX_PACK_BYTES)throw new IOException("pack is "+before.size()+" bytes, and the most is "+MAX_PACK_BYTES);
        final MessageDigest sha;
        try{sha=MessageDigest.getInstance("SHA-1");}catch(NoSuchAlgorithmException e){throw new AssertionError(e);}
        long count=0;
        try(var file=FileChannel.open(absolute,StandardOpenOption.READ,LinkOption.NOFOLLOW_LINKS)){
            var buffer=ByteBuffer.allocate(PIECE);
            while(file.read(buffer)>0){
                count+=buffer.position();
                if(count>MAX_PACK_BYTES)throw new IOException("pack grew beyond "+MAX_PACK_BYTES+" bytes while hashing");
                buffer.flip();sha.update(buffer);buffer.clear();
            }
        }
        if(count!=before.size()||!same(before,attributes(absolute)))throw new IOException("pack changed while hashing");
        String hash=HexFormat.of().formatHex(sha.digest());
        synchronized(this){
            if(closed)throw new IOException("pack downloads closed");
            packs.put(hash,new Pack(absolute,fileName,count,before));
        }
        return hash;
    }
    public synchronized boolean withdraw(String hash){return packs.remove(hash)!=null;}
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
        synchronized(this){pack=closed?null:packs.get(request.hash());}
        if(pack==null){refuse(out,404,0);return;}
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
        active.clear();packs.clear();watcher.shutdownNow();
    }
}
