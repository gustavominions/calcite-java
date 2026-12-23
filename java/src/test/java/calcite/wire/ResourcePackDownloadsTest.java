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
                var entry=new ZipEntry("assets/test/file.bin");entry.setTime(0);out.putNextEntry(entry);out.write(file);out.closeEntry();
            }
            byte[] bytes=Files.readAllBytes(zip);long size=bytes.length;
            var loop=InetAddress.getLoopbackAddress();
            try(var server=PreparedCohortListener.bind(new InetSocketAddress(loop,0),500,3000,4,
                    ()->new WireServer.Status(20,1,"resource range fixture"));var worker=Executors.newSingleThreadExecutor()){
                var downloads=new ResourcePackDownloads("/packs/");
                String hash=downloads.publish(zip,"stock pack.zip");
                same(hash,HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(bytes)),"actual published hash");
                server.withPackDownloads(downloads);
                var address=server.boundAddress();String target="/packs/"+hash+".zip",root="/"+hash+".zip";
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
        System.out.println("resource packs: native range cases, actual file GET/HEAD/206/416, exact bytes, bounded HTTP, same-port Minecraft status");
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
