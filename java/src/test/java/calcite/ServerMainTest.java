package calcite;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.Arrays;
import java.util.Base64;
import java.util.Comparator;
import java.util.concurrent.*;
import java.util.regex.*;
import java.util.stream.Collectors;

/** Runs the actual CLI in a child JVM, using an independent minimal status/login wire client. */
public final class ServerMainTest {
    private static final String ICON = "iVBORw0KGgoAAAANSUhEUgAAAEAAAABACAYAAACqaXHeAAAAmUlEQVR4nO3QMREAIBDAsBeDGoTg3wHIyECH7L3O2uf+bHSA1gAdoDVAB2gN0AFaA3SA1gAdoDVAB2gN0AFaA3SA1gAdoDVAB2gN0AFaA3SA1gAdoDVAB2gN0AFaA3SA1gAdoDVAB2gN0AFaA3SA1gAdoDVAB2gN0AFaA3SA1gAdoDVAB2gN0AFaA3SA1gAdoDVAB2gN0AHaA8rpMbQS/hWbAAAAAElFTkSuQmCC";
    private static void check(boolean ok,String what){if(!ok)throw new AssertionError(what);}
    private static void varint(OutputStream out,int value)throws IOException{
        do{int low=value&127;value>>>=7;out.write(low|(value==0?0:128));}while(value!=0);
    }
    private static int varint(InputStream in)throws IOException{
        int value=0;for(int i=0;i<5;i++){int b=in.read();if(b<0)throw new EOFException();
            value|=(b&127)<<(7*i);if((b&128)==0)return value;}throw new IOException("long VarInt");
    }
    private static void send(OutputStream out,byte[] data)throws IOException{varint(out,data.length);out.write(data);out.flush();}
    private static DataInputStream receive(InputStream in)throws IOException{
        int n=varint(in);check(n>0&&n<20000,"frame length");
        byte[] b=in.readNBytes(n);check(b.length==n,"truncated frame");return new DataInputStream(new ByteArrayInputStream(b));
    }
    private static String string(InputStream in)throws IOException{
        int n=varint(in);check(n>=0 && n<20000,"string length");
        byte[] b=in.readNBytes(n);check(b.length==n,"truncated string");return new String(b,StandardCharsets.UTF_8);
    }
    private static void connect(int port,boolean login)throws Exception {
        try(var s=new Socket()){
            s.connect(new InetSocketAddress("127.0.0.1",port),3000);s.setSoTimeout(3000);
            var out=s.getOutputStream();var in=s.getInputStream();var hs=new ByteArrayOutputStream();
            hs.write(0);varint(hs,779);varint(hs,9);hs.write("localhost".getBytes(StandardCharsets.UTF_8));
            new DataOutputStream(hs).writeShort(port);hs.write(login?2:1);send(out,hs.toByteArray());
            if(login){
                var hello=new ByteArrayOutputStream();hello.write(0);hello.write(4);hello.write("Test".getBytes(StandardCharsets.UTF_8));
                hello.write(new byte[16]);send(out,hello.toByteArray());
                var frame=receive(in);check(varint(frame)==0&&string(frame).contains("playable login is not implemented"),"login must be closed");
                check(in.read()==-1,"connection must be closed after denial");
            }else{
                send(out,new byte[]{0});var status=receive(in);
                check(varint(status)==0,"status id");var json=string(status);
                check(json.contains("\"protocol\":779")&&json.contains("login closed"),"truthful status: "+json);
                check(json.contains("\"favicon\":\"data:image/png;base64,"+ICON+"\""),"working directory server icon");
                long token=0x183ad882b910d5a2L;var ping=new ByteArrayOutputStream();ping.write(1);new DataOutputStream(ping).writeLong(token);
                send(out,ping.toByteArray());var pong=receive(in);
                check(varint(pong)==1&&pong.readLong()==token&&pong.available()==0,"pong");
            }
        }
    }
    public static void main(String[] args)throws Exception{
        var tmp=Files.createTempDirectory("calcite-java-server-test");
        var exe=Path.of(System.getProperty("java.home"),"bin","java").toString();
        Files.write(tmp.resolve("server-icon.png"),Base64.getDecoder().decode(ICON));
        String classpath=Arrays.stream(System.getProperty("java.class.path").split(Pattern.quote(File.pathSeparator)))
            .map(path->Path.of(path).toAbsolutePath().toString()).collect(Collectors.joining(File.pathSeparator));
        var p=new ProcessBuilder(exe,"-cp",classpath,"calcite.ServerMain","--port","0","--ticks","30","--data",tmp.toString())
            .directory(tmp.toFile()).redirectErrorStream(true).start();
        try(var log=p.inputReader(StandardCharsets.UTF_8)){
            String line=CompletableFuture.supplyAsync(()->{try{return log.readLine();}catch(IOException e){throw new UncheckedIOException(e);}}).get(8,TimeUnit.SECONDS);
            var match=Pattern.compile("^Listening on 127\\.0\\.0\\.1:(\\d+) ").matcher(String.valueOf(line));
            check(match.find(),"loopback bind: "+line);int port=Integer.parseInt(match.group(1));
            connect(port,false);connect(port,true);check(p.waitFor(8,TimeUnit.SECONDS)&&p.exitValue()==0,"clean child exit");
            check(log.lines().anyMatch(s->s.equals("Stopped after 30 completed ticks.")),"completed tick barrier");
        }finally{
            if(p.isAlive()){p.destroyForcibly();p.waitFor(4,TimeUnit.SECONDS);}
            try(var paths=Files.walk(tmp)){for(var path:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(path);}
        }
        System.out.println("Server entry: real TCP status, ping, fail-closed login and finite tick shutdown passed");
    }
}
