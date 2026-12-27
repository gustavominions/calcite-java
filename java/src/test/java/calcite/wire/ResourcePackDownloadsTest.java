package calcite.wire;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public final class ResourcePackDownloadsTest {
    private static final TcpFrameCodec FRAMES=TcpFrameCodec.uncompressed();
    public static void main(String[] args)throws Exception{
        nativeRanges();
        var dir=Files.createTempDirectory("stock-pack-range");
        try{
            byte[] file=new byte[1_000_000];new Random(42).nextBytes(file);
            Path zip=dir.resolve("owner.zip");
            try(var out=new ZipOutputStream(Files.newOutputStream(zip))){
                var meta=new ZipEntry("pack.mcmeta");meta.setTime(0);out.putNextEntry(meta);
                out.write("{\"pack\":{\"description\":\"fixture\",\"min_format\":[104,0],\"max_format\":[104,0]}}".getBytes(StandardCharsets.UTF_8));out.closeEntry();
                var entry=new ZipEntry("assets/test/file.bin");entry.setTime(0);out.putNextEntry(entry);out.write(file);out.closeEntry();
            }
            byte[] bytes=Files.readAllBytes(zip);long size=bytes.length;
            var loop=InetAddress.getLoopbackAddress();
            try(var server=PreparedCohortListener.bind(new InetSocketAddress(loop,0),500,3000,4,
                    ()->new WireServer.Status(20,1,"resource range fixture"));var worker=Executors.newSingleThreadExecutor()){
                var downloads=new ResourcePackDownloads("/packs/");
                String hash=downloads.publish(zip,"stock pack.zip");
                same(hash,HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(bytes)),"actual published hash");
                // Actual invalid owner artifacts must never enter the live
                // hash map or retire the already verified valid pack.
                for(String name:List.of("nested","directory","missing","uppercase")){
                    Path refused=dir.resolve(name+".zip");
                    try(var out=new ZipOutputStream(Files.newOutputStream(refused))){
                        var entry=new ZipEntry(name.equals("nested")?"assets/test/pack.mcmeta":
                                name.equals("directory")?"pack.mcmeta/":name.equals("uppercase")?"Pack.mcmeta":"assets/test/file.bin");
                        out.putNextEntry(entry);out.closeEntry();
                    }
                    rejectPack(downloads,refused,"pack.mcmeta");
                }
                Path malformed=dir.resolve("malformed.zip");Files.writeString(malformed,"not a ZIP");
                rejectPack(downloads,malformed,"zip");
                Path broken=dir.resolve("broken-local.zip");byte[] corrupt=bytes.clone();corrupt[0]=0;
                Files.write(broken,corrupt);rejectPack(downloads,broken,"zip");
                Path mismatch=dir.resolve("mismatched-root.zip");corrupt=bytes.clone();corrupt[30]='x';
                Files.write(mismatch,corrupt);rejectPack(downloads,mismatch,"root");
                Path duplicate=dir.resolve("duplicate-root.zip");
                try(var out=new ZipOutputStream(Files.newOutputStream(duplicate))){
                    for(String name:List.of("pack.mcmeta","fake.mcmeta")){
                        out.putNextEntry(new ZipEntry(name));out.closeEntry();
                    }
                }
                byte[] dup=Files.readAllBytes(duplicate),fake="fake.mcmeta".getBytes(StandardCharsets.US_ASCII),
                        real="pack.mcmeta".getBytes(StandardCharsets.US_ASCII);
                int matches=0;for(int i=0;i<=dup.length-fake.length;i++)
                    if(Arrays.mismatch(dup,i,i+fake.length,fake,0,fake.length)==-1){
                        System.arraycopy(real,0,dup,i,real.length);matches++;
                    }
                check(matches==2,"duplicate root fixture");
                Files.write(duplicate,dup);rejectPack(downloads,duplicate,"ambiguous");
                Path breadth=dir.resolve("excessive-directory.zip");byte[] wide=bytes.clone();
                var tail=java.nio.ByteBuffer.wrap(wide).order(java.nio.ByteOrder.LITTLE_ENDIAN);
                int end=wide.length-22;
                check(tail.getInt(end)==0x06054b50,"fixture end of directory");
                tail.putInt(end+12,33<<20);Files.write(breadth,wide);rejectPack(downloads,breadth,"directory");
                Path zip64=dir.resolve("zip64-locator.zip");byte[] locator=bytes.clone();
                java.nio.ByteBuffer.wrap(locator).order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt(end-20,0x07064b50);
                Files.write(zip64,locator);rejectPack(downloads,zip64,"zip64");
                // Native opens but does not parse pack.mcmeta's contents;
                // an exact empty root is a real entry, not a folder.
                Path emptyMeta=dir.resolve("empty-meta.zip");
                try(var out=new ZipOutputStream(Files.newOutputStream(emptyMeta))){
                    out.putNextEntry(new ZipEntry("pack.mcmeta"));out.closeEntry();
                    out.setComment("ordinary ZIP comment");
                }
                String emptyHash=downloads.publish(emptyMeta,"empty meta.zip");
                check(downloads.withdraw(emptyHash),"exact root need not be inflated");
                server.withPackDownloads(downloads);
                var address=server.boundAddress();String target="/packs/"+hash+".zip",root="/"+hash+".zip";
                // Explicit local folder artifact is a real separately
                // produced ZIP; only this fixture registers and serves it.
                Path folder=dir.resolve("folder");
                Files.createDirectories(folder.resolve("assets/test"));
                Files.writeString(folder.resolve("pack.mcmeta"),"{}");
                Files.write(folder.resolve("assets/test/data.bin"),new byte[]{7,8,9});
                var made=calcite.world.LocalResourcePackBuilder.build(folder,dir.resolve("built.zip"));
                byte[] builtBytes=Files.readAllBytes(made.archive());
                String builtHash=downloads.publish(made.archive(),"stock pack.zip");
                same(builtHash,made.sha1(),"local folder content address");
                response(request(server,worker,()->connect(address),"GET /packs/"+builtHash+".zip HTTP/1.1\r\n\r\n",false),
                        200,builtBytes.length,0,0,builtBytes);
                check(downloads.withdraw(builtHash),"local folder publication");
                var a=request(server,worker,()->connect(address),"GET "+target+" HTTP/1.1\r\nRange: bytes=500-599\r\n\r\n",true);
                response(a,206,size,500,599,Arrays.copyOfRange(bytes,500,600));
                response(request(server,worker,()->connect(address),"GET "+root+" HTTP/1.0\r\nRange: bytes=-22\r\n\r\n",false),
                        206,size,size-22,size-1,Arrays.copyOfRange(bytes,bytes.length-22,bytes.length));
                response(request(server,worker,()->connect(address),"GET "+target+" HTTP/1.1\r\nRange: Bytes="+(size-3)+"-\r\n\r\n",false),
                        206,size,size-3,size-1,Arrays.copyOfRange(bytes,bytes.length-3,bytes.length));
                response(request(server,worker,()->connect(address),"GET "+target+" HTTP/1.1\r\nRange: bytes=0-9999999999999999999\r\n\r\n",false),
                        206,size,0,size-1,bytes);
                response(request(server,worker,()->connect(address),"HEAD "+target+" HTTP/1.1\r\nRange: bytes=0-1\r\n\r\n",false),
                        200,size,0,0,new byte[0]);
                // A duplicate Range or any If-Range is an ordinary complete GET in Calx.
                for(String headers:List.of("Range: bytes=0-1\r\nRange: bytes=2-3\r\n",
                        "Range: bytes=0-1\r\nIf-Range: another\r\n","Range: bytes=1-2,5-6\r\n")){
                    response(request(server,worker,()->connect(address),"GET "+target+" HTTP/1.1\r\n"+headers+"\r\n",false),
                            200,size,0,0,bytes);
                }
                for(String range:List.of("bytes="+size+"-","bytes=-0")){
                    var reply=request(server,worker,()->connect(address),"GET "+target+" HTTP/1.1\r\nRange: "+range+"\r\n\r\n",false);
                    same(new String(reply,StandardCharsets.US_ASCII),"HTTP/1.1 416 Range Not Satisfiable\r\nContent-Range: bytes */"+size+
                            "\r\nContent-Length: 0\r\nConnection: close\r\n\r\n","unsatisfiable");
                }
                for(String name:List.of(target+"?q=1",target.replace("/packs/","/packs/../packs/"),target.replace(hash,hash.toUpperCase(Locale.ROOT)),
                        target.replace(hash,"0".repeat(40)),target.replace("/packs/","/%70acks/"))){
                    var reply=request(server,worker,()->connect(address),"GET "+name+" HTTP/1.1\r\n\r\n",false);
                    refusal(reply,"404 Not Found");
                }
                refusal(request(server,worker,()->connect(address),"GET "+target+" HTTP/2.0\r\n\r\n",false),"400 Bad Request");
                refusal(request(server,worker,()->connect(address),"GET "+target+" HTTP/1.1\r\nX-Long: "+"a".repeat(16500)+"\r\n\r\n",false),
                        "431 Request Header Fields Too Large");
                // A game handshake can start with G or H as its length byte. Neither is an HTTP GET.
                for(int hostLength:List.of(64,65)){
                    var pending=worker.submit(()->serve(server));try(var client=connect(address)){
                        byte[] hand=new MinecraftProtocol.Handshake(MinecraftProtocol.PROTOCOL_VERSION,"a".repeat(hostLength),
                                address.getPort(),MinecraftProtocol.Intent.STATUS).encode();
                        check(hand.length=='G'||hand.length=='H',"collision with HTTP initial length");
                        FRAMES.write(client.getOutputStream(),hand);
                        FRAMES.write(client.getOutputStream(),new byte[]{0});
                        FRAMES.write(client.getOutputStream(),new PacketWriter().varInt(1).i64(17).toByteArray());
                        var status=new PacketReader(FRAMES.read(client.getInputStream()));
                        same(status.varInt(),0,"status packet");check(status.string(32767).contains("resource range fixture"),"status body");status.finish();
                        var pong=new PacketReader(FRAMES.read(client.getInputStream()));same(pong.varInt(),1,"pong");same(pong.i64(),17L,"nonce");pong.finish();
                        check(client.getInputStream().read()==-1,"status closes");
                    }pending.get(5,TimeUnit.SECONDS);
                }
                // A changed artifact is never served under an older content address, and withdrawn entries disappear.
                Files.write(zip,new byte[]{42},StandardOpenOption.APPEND);
                var changed=request(server,worker,()->connect(address),"GET "+target+" HTTP/1.1\r\n\r\n",false);
                check(new String(changed,StandardCharsets.US_ASCII).startsWith("HTTP/1.1 503 Service Unavailable\r\nRetry-After: 5\r\n"),"changed file refused");
                check(downloads.withdraw(hash),"withdraw");
                refusal(request(server,worker,()->connect(address),"GET "+target+" HTTP/1.1\r\n\r\n",false),"404 Not Found");
            }
        }finally{try(var paths=Files.walk(dir)){for(var f:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
        System.out.println("resource packs: exact root ZIP admission and malformed refusals; native range cases, actual file GET/HEAD/206/416, exact bytes, bounded HTTP, same-port Minecraft status");
    }
    private static void rejectPack(ResourcePackDownloads downloads,Path file,String reason)throws Exception{
        try{downloads.publish(file,"refused.zip");throw new AssertionError("invalid pack published: "+file);}
        catch(IOException refused){check(refused.getMessage().toLowerCase(Locale.ROOT).contains(reason),refused.toString());}
    }
    private static void nativeRanges(){
        String[] inputs={"bytes=0-499","bytes=500-","bytes=-22","Bytes = 1-1"," BYTES= 1 - 1 ","bytes=900-5000","bytes=-5000","bytes=999-","bytes=1000-","bytes=-0",
                "bytes=5-4","bytes=0-1,5-6","bytes=","bytes=-","bytes=a-b","bytes=1","lines=1-2","","bytes=99999999999999999999-"};
        int[] kind={1,1,1,0,1,1,1,1,2,2,0,0,0,0,0,0,0,0,0};
        long[][] bounds={{0,499},{500,999},{978,999},{0,0},{1,1},{900,999},{0,999},{999,999}};
        for(int i=0;i<inputs.length;i++){
            var r=ResourcePackDownloads.byteRange(inputs[i],1000);same(r.kind().ordinal(),kind[i],inputs[i]);
            if(kind[i]==1){same(r.first(),bounds[i][0],inputs[i]);same(r.last(),bounds[i][1],inputs[i]);}
        }
        for(String x:List.of("bytes=0-","bytes=-1"))same(ResourcePackDownloads.byteRange(x,0).kind(),
                ResourcePackDownloads.Kind.UNSATISFIABLE,"empty file");
    }
    @FunctionalInterface private interface Connect{Socket get()throws IOException;}
    private static Socket connect(InetSocketAddress to)throws IOException{
        var s=new Socket();s.setSoTimeout(5000);s.connect(to,5000);return s;
    }
    private static Void serve(PreparedCohortListener server)throws Exception{
        var session=new LoginConfigurationSession((name,digest,address)->{throw new AssertionError("unexpected login");},
                new LoginConfigurationSession.Configuration("test",List.of("minecraft:vanilla"),List.of(),List.of(),List.of()),
                new UUID(0,1),TcpFrameCodec.DISABLED,false);
        try(var c=server.accept()){
            same(c.run(session,new LoginConfigurationSession.VerifiedSpawnPreparation(){
                @Override protected LoginConfigurationSession.VerifiedPreparedSpawn prepareVerified(LoginConfigurationSession.VerifiedPreparation receipt){
                    throw new AssertionError("pack reached world owner");
                }
            },()->{throw new AssertionError("pack used login slot");}),null,"not a login");
        }
        return null;
    }
    private static byte[] request(PreparedCohortListener server,ExecutorService worker,Connect connect,String text,boolean split)throws Exception{
        var pending=worker.submit(()->serve(server));byte[] reply;
        try(var socket=connect.get()){
            var out=socket.getOutputStream();byte[] bytes=text.getBytes(StandardCharsets.UTF_8);
            if(split){out.write(bytes,0,1);out.flush();Thread.sleep(10);out.write(bytes,1,bytes.length-1);}else out.write(bytes);
            out.flush();reply=socket.getInputStream().readAllBytes();
        }
        pending.get(5,TimeUnit.SECONDS);return reply;
    }
    private static void response(byte[] actual,int status,long size,long first,long last,byte[] body){
        boolean part=status==206;String head="HTTP/1.1 "+(part?"206 Partial Content":"200 OK")+"\r\nContent-Type: application/zip\r\nContent-Length: "+
                (part?last-first+1:size)+"\r\n"+(part?"Content-Range: bytes "+first+"-"+last+"/"+size+"\r\n":"")+
                "Accept-Ranges: bytes\r\nContent-Disposition: attachment; filename=\"stock pack.zip\"\r\nConnection: close\r\n\r\n";
        byte[] expected=head.getBytes(StandardCharsets.US_ASCII);
        check(actual.length==expected.length+body.length,"HTTP body length");
        check(Arrays.equals(expected,Arrays.copyOf(actual,expected.length)),"native HTTP header");
        check(Arrays.equals(body,Arrays.copyOfRange(actual,expected.length,actual.length)),"exact file slice");
    }
    private static void refusal(byte[] actual,String status){
        same(new String(actual,StandardCharsets.US_ASCII),"HTTP/1.1 "+status+"\r\nContent-Length: 0\r\nConnection: close\r\n\r\n","refusal");
    }
    private static void check(boolean v,String message){if(!v)throw new AssertionError(message);}
    private static void same(Object a,Object b,String message){check(Objects.equals(a,b),message+": "+a+" != "+b);}
}
