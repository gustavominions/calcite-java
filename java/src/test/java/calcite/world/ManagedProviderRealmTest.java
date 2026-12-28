package calcite.world;

import calcite.plugin.*;
import calcite.plugin.CalciteV1StorageWire.*;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.util.*;
import java.util.jar.*;
import java.util.zip.GZIPOutputStream;

/** Real trusted SPI JAR with persistent physical revisioned chunk/entity/POI provider files. */
public final class ManagedProviderRealmTest {
    private static final String ID="local:realm",TARGET="local:store",WORLD="102030405060708090a0b0c0d0e0f001";
    private static final Position POS=new Position(1,-2);
    public static final class Provider implements LocalStorageProvider {
        public void onLoad(PluginContext ignored){}
        public Optional<Claim> localStorageClaim(String target){return TARGET.equals(target)?Optional.of(new Claim(TARGET,7)):Optional.empty();}
        public LocalStorageProvider.Reader openLocalStorageReader(Path directory,Claim claim)throws IOException{
            if(!directory.getFileName().toString().equals("local"))throw new IOException("incorrect provider root");
            return new ManagedProviderRealmTest.Reader(directory);
        }
    }
    public static final class Reader implements LocalStorageProvider.Reader {
        final Path directory;boolean open;
        Reader(Path directory){this.directory=directory;}
        static void verify(boolean yes,String why)throws IOException{if(!yes)throw new IOException(why);}
        static void trace(String line)throws IOException{Files.writeString(Path.of(System.getProperty("calcite.test.provider.trace")),line+"\n",StandardOpenOption.CREATE,StandardOpenOption.APPEND);}
        public byte[] invoke(byte[] input)throws IOException{
                var request=ByteBuffer.wrap(input).order(ByteOrder.LITTLE_ENDIAN);
                verify(request.getInt()==1,"native provider wire v1");int op=request.getInt();byte[] answer;
                if(op==0){
                    byte[] world=new byte[16];request.get(world);int n=request.getInt();byte[] name=new byte[n];request.get(name);
                    verify(HexFormat.of().formatHex(world).equals(WORLD)&&new String(name,java.nio.charset.StandardCharsets.UTF_8).equals(ID),"pinned world identity");
                    verify(request.getInt()==7,"format");long handle=request.getLong();verify(handle!=0,"fresh handle");trace("open "+handle);
                    open=true;answer=new byte[]{0};
                }else{
                    verify(open,"request on closed owner");
                    switch(op){
                        case 1->{open=false;trace("close");answer=new byte[]{0};}
                        case 2->{int k=Byte.toUnsignedInt(request.get());int x=request.getInt(),z=request.getInt();
                            if(Boolean.getBoolean("calcite.test.provider.fault"))throw new IOException("physical provider failed");
                            if(Boolean.getBoolean("calcite.test.provider.mutate"))Files.writeString(directory.getParent().resolve("pin.txt"),"changed");
                            var row=directory.resolve(k+"."+x+"."+z+".dat");
                            if(!Files.isRegularFile(row,LinkOption.NOFOLLOW_LINKS))answer=new byte[]{1};
                            else{byte[] data=Files.readAllBytes(row);answer=ByteBuffer.allocate(21+data.length-16).order(ByteOrder.LITTLE_ENDIAN).put((byte)0)
                                    .put(data,0,16).putInt(data.length-16).put(data,16,data.length-16).array();}
                        }
                        case 5->{verify(request.getLong()==0,"read-only flush sequence");answer=ByteBuffer.allocate(9).order(ByteOrder.LITTLE_ENDIAN).put((byte)0).putLong(0).array();}
                        case 6->{int k=Byte.toUnsignedInt(request.get());int x=request.getInt(),z=request.getInt();var out=ByteBuffer.allocate(129).order(ByteOrder.LITTLE_ENDIAN).put((byte)0);
                            for(int j=0;j<16;j++)out.putLong(x==0&&z==-1&&j==15?1L<<1:0);answer=out.array();}
                        case 7->{request.get();answer=ByteBuffer.allocate(13).order(ByteOrder.LITTLE_ENDIAN).put((byte)0).putInt(1).putInt(0).putInt(-1).array();}
                        default->throw new AssertionError("unrequested write/other provider operation "+op);
                    }
                }
                return answer;
        }
        @Override public void close()throws IOException{trace("release");}
    }
    static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    interface Attempt{void run()throws Exception;}
    static void refused(Attempt action)throws Exception{try{action.run();}catch(IOException expected){return;}throw new AssertionError("unexpected provider admission");}
    static CompoundTag descriptor(String target){return new CompoundTag(Map.of("dimension_type",new StringTag("minecraft:overworld"),
            "generator",new StringTag("minecraft:normal"),"seed",new LongTag(7),"storage",new StringTag(target)));}
    static Path jar(Path root)throws IOException{
        var file=root.resolve("local.jar");var manifest=new Manifest();var attrs=manifest.getMainAttributes();
        attrs.putValue("Manifest-Version","1.0");attrs.putValue("Calcite-Java-SPI","1");attrs.putValue("Calcite-Plugin-Id","local");attrs.putValue("Calcite-Plugin-Version","1.0.0");
        try(var out=new JarOutputStream(Files.newOutputStream(file),manifest)){
            for(var type:List.of(Provider.class,Reader.class)){String path=type.getName().replace('.','/')+".class";out.putNextEntry(new JarEntry(path));
                try(var in=type.getClassLoader().getResourceAsStream(path)){Objects.requireNonNull(in).transferTo(out);}out.closeEntry();}
            out.putNextEntry(new JarEntry("META-INF/services/calcite.plugin.CalcitePlugin"));out.write((Provider.class.getName()+"\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));out.closeEntry();
        }return file;
    }
    static void row(Path store,Kind kind,byte[] payload)throws IOException{
        byte[] rev=new byte[16];Arrays.fill(rev,(byte)(kind.ordinal()+1));
        Files.write(store.resolve(kind.ordinal()+".1.-2.dat"),ByteBuffer.allocate(16+payload.length).put(rev).put(payload).array());
    }
    public static void main(String[] args)throws Exception{
        var assets=Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_PLAY_ASSETS")));
        var temp=Files.createTempDirectory("local-provider-owner");var root=temp.resolve("world");
        try{
            StockWorldInitializer.createFlat(root,assets,99);var store=root.resolve("dimensions/local/realm/storage/local");Files.createDirectories(store);
            var folder=store.getParent().getParent();var pin=store.getParent().resolve("pin.txt");
            String pinText="calcite storage pin\nformat=1\nprovider=local\nprovider-format=7\nworld="+WORLD+"\n";Files.writeString(pin,pinText);
            try(var out=new GZIPOutputStream(Files.newOutputStream(folder.resolve("calcite-world.dat")))){out.write(NbtCodec.writeNamed(new Named("",descriptor(TARGET))));}
            var payloads=List.of(ChunkNbtDocument.createFull(new ChunkPos(1,-2),-4).bytes(),
                    ChunkSidecarNbt.write(new CompoundTag(Map.of("Position",new IntArrayTag(new int[]{1,-2}),"Entities",new ListTag(0,List.of())))),
                    ChunkSidecarNbt.write(new CompoundTag(Map.of("Sections",new CompoundTag(Map.of())))));
            for(var kind:Kind.values())row(store,kind,payloads.get(kind.ordinal()));
            var journal=temp.resolve("journal");Files.createDirectory(journal);var jar=jar(temp);var trace=temp.resolve("provider-trace");System.setProperty("calcite.test.provider.trace",trace.toString());
            var keys=new ArrayList<Key>();for(var kind:Kind.values())keys.add(new Key(kind,POS));keys.add(new Key(Kind.CHUNK,new Position(2,-2)));
            try(var host=new PluginHost(temp.resolve("plugin-data"),Set.of("local"))){
                host.loadTrusted(jar);
                for(int i=0;i<2;i++)try(var save=SavedWorldStart.open(root)){
                    var result=save.readManagedProvider("local",ID,descriptor(TARGET),journal,host,keys);
                    check(result.world().equals(WORLD)&&result.format()==7&&result.rows().size()==4&&result.presence().size()==3,"real provider report");
                    for(int n=0;n<3;n++)check(Arrays.equals(result.rows().get(n).payload().orElseThrow().bytes(),payloads.get(n)),"raw physical NBT");
                    check(result.rows().get(3).revision().isEmpty()&&result.rows().get(3).payload().isEmpty(),"missing not tombstone");
                    refused(()->save.readManagedProvider("other",ID,descriptor(TARGET),journal,host,keys));
                    refused(()->save.readManagedProvider("local",ID,descriptor("local:other"),journal,host,keys));
                    Files.writeString(journal.resolve("journal-1.bin"),"pending native recovery");
                    refused(()->save.readManagedProvider("local",ID,descriptor(TARGET),journal,host,keys));Files.delete(journal.resolve("journal-1.bin"));
                }
                var first=Files.readAllLines(trace);check(first.size()==6&&first.get(0).startsWith("open ")&&first.get(3).startsWith("open ")
                        &&!first.get(0).equals(first.get(3))&&first.get(1).equals("close")&&first.get(2).equals("release")&&first.get(4).equals("close")&&first.get(5).equals("release"),"cold owner lifecycle");
                try(var save=SavedWorldStart.open(root)){
                    System.setProperty("calcite.test.provider.fault","true");refused(()->save.readManagedProvider("local",ID,descriptor(TARGET),journal,host,keys));System.clearProperty("calcite.test.provider.fault");
                    System.setProperty("calcite.test.provider.mutate","true");refused(()->save.readManagedProvider("local",ID,descriptor(TARGET),journal,host,keys));System.clearProperty("calcite.test.provider.mutate");Files.writeString(pin,pinText);
                }
                host.unload("local",false);
                try(var save=SavedWorldStart.open(root)){refused(()->save.readManagedProvider("local",ID,descriptor(TARGET),journal,host,keys));}
            }
            var lines=Files.readAllLines(trace);check(Files.readString(pin).equals(pinText)&&lines.stream().filter(l->l.startsWith("open ")).count()==4
                    &&lines.stream().filter(l->l.equals("release")).count()==4,"pin and released faulted/withdrawn owners");
            for(var kind:Kind.values())check(Arrays.equals(Arrays.copyOfRange(Files.readAllBytes(store.resolve(kind.ordinal()+".1.-2.dat")),16,16+payloads.get(kind.ordinal()).length),payloads.get(kind.ordinal())),"physical source unchanged");
            System.out.println("managed provider: actual physical 3 record families, 2 cold opens, exact pin/target/format, pending journal/foreign/stale/fault refusal, no guest grant or write");
        }finally{try(var files=Files.walk(temp)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
