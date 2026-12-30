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
            return new ManagedProviderRealmTest.Reader(directory,false);
        }
        @Override public LocalStorageProvider.Reader openLocalStorageWriter(Path directory,Claim claim)throws IOException{
            return new ManagedProviderRealmTest.Reader(directory,true);
        }
    }
    public static final class Reader implements LocalStorageProvider.Reader {
        final Path directory;final boolean writing;final Thread owner=Thread.currentThread();boolean open;long sequence;
        final Map<Path,byte[]> pending=new LinkedHashMap<>();
        Reader(Path directory,boolean writing){this.directory=directory;this.writing=writing;}
        static void verify(boolean yes,String why)throws IOException{if(!yes)throw new IOException(why);}
        static void trace(String line)throws IOException{Files.writeString(Path.of(System.getProperty("calcite.test.provider.trace")),line+"\n",StandardOpenOption.CREATE,StandardOpenOption.APPEND);}
        static String sha(byte[] bytes)throws IOException{try{return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes));}
            catch(java.security.NoSuchAlgorithmException impossible){throw new IOException(impossible);}}
        public byte[] invoke(byte[] input)throws IOException{
                verify(Thread.currentThread()==owner,"provider callback left its physical worker");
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
                        case 3,4->{
                            verify(writing,"read-only provider was lent write");
                            int k=Byte.toUnsignedInt(request.get());int x=request.getInt(),z=request.getInt();long nextSequence=request.getLong();
                            verify(nextSequence==sequence+1,"provider sequence not contiguous");int present=Byte.toUnsignedInt(request.get());
                            byte[] base=null;if(present==1){base=new byte[16];request.get(base);}else verify(present==0,"revision flag");
                            byte[] next=new byte[16];request.get(next);byte[] payload=new byte[0];
                            if(op==3){payload=new byte[request.getInt()];request.get(payload);}
                            Path path=directory.resolve(k+"."+x+"."+z+".dat");
                            byte[] old=Files.isRegularFile(path)?Files.readAllBytes(path):null;
                            verify(Arrays.equals(base,old==null?null:Arrays.copyOf(old,16)),"fixture physical source revision");
                            Path journal=Path.of(System.getProperty("calcite.test.provider.journal")).resolve("journal-1.bin");
                            verify(Files.isRegularFile(journal)&&Files.size(journal)>100,"provider received write without named complete journal");
                            if(Boolean.getBoolean("calcite.test.provider.traceFrames")){
                                byte[] framed=Files.readAllBytes(journal);int at="calcite-rescue\n".length(),count=0;
                                var wire=ByteBuffer.wrap(framed).order(ByteOrder.LITTLE_ENDIAN);
                                while(at+8<=framed.length){int size=wire.getInt(at);if(size<20||at+8L+size>framed.length)break;count++;at+=8+size;}
                                verify(count>=2,"provider write missing complete frame");trace("frame "+(count-1)+" key "+x);
                            }
                            long delay=Long.getLong("calcite.test.provider.slowWrite",0L);
                            if(delay>0)try{Thread.sleep(delay);}catch(InterruptedException cancelled){throw new InterruptedIOException("fixture write interrupted");}
                            trace("write "+k+" "+nextSequence);
                            if(Integer.getInteger("calcite.test.provider.faultX",Integer.MIN_VALUE)==x)throw new IOException("fixture checkpoint instance fault");
                            if(Boolean.getBoolean("calcite.test.provider.refuse")&&k==1||Boolean.getBoolean("calcite.test.provider.refuseChunk")&&k==0||Integer.getInteger("calcite.test.provider.refuseX",Integer.MIN_VALUE)==x){answer=new byte[]{3,0,0,0,0,0};break;}
                            trace("take "+k+" "+sha(payload));
                            pending.put(path,ByteBuffer.allocate(16+payload.length).put(next).put(payload).array());sequence=nextSequence;
                            answer=ByteBuffer.allocate(17).put((byte)0).put(next).array();
                        }
                        case 5->{
                            verify(request.getLong()==sequence,"provider flush sequence");
                            if(writing){trace("flush "+sequence);
                                long slow=Long.getLong("calcite.test.provider.slowFlush",0L);
                                if(slow>0)try{Thread.sleep(slow);}catch(InterruptedException budget){
                                    trace("flush interrupted");
                                    if(!Boolean.getBoolean("calcite.test.provider.ignoreOnce"))throw new InterruptedIOException("fixture slow disk interrupted");
                                    try{Thread.sleep(150);}catch(InterruptedException second){throw new InterruptedIOException("fixture cleanup interrupted");}
                                }
                                long spin=Long.getLong("calcite.test.provider.cpuFlush",0L);
                                if(spin>0){var bean=java.lang.management.ManagementFactory.getThreadMXBean();long start=bean.getCurrentThreadCpuTime();
                                    while(bean.getCurrentThreadCpuTime()-start<spin*1_000_000L){
                                        if(Thread.interrupted()){trace("cpu interrupted");throw new InterruptedIOException("fixture spinning provider interrupted");}
                                    }
                                }
                                for(var entry:pending.entrySet()){
                                    Path tmp=Files.createTempFile(directory,".provider-row-",".tmp");
                                    try(var channel=java.nio.channels.FileChannel.open(tmp,StandardOpenOption.WRITE)){
                                        var body=ByteBuffer.wrap(entry.getValue());while(body.hasRemaining())channel.write(body);channel.force(true);
                                    }
                                    Files.move(tmp,entry.getKey(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
                                }
                                try(var dir=java.nio.channels.FileChannel.open(directory,StandardOpenOption.READ)){dir.force(true);}
                                pending.clear();
                            }
                            answer=ByteBuffer.allocate(9).order(ByteOrder.LITTLE_ENDIAN).put((byte)0).putLong(sequence).array();
                        }
                        case 6->{int k=Byte.toUnsignedInt(request.get());int x=request.getInt(),z=request.getInt();var out=ByteBuffer.allocate(129).order(ByteOrder.LITTLE_ENDIAN).put((byte)0);
                            for(int j=0;j<16;j++)out.putLong(x==0&&z==-1&&j==15?1L<<1:0);answer=out.array();}
                        case 7->{request.get();answer=ByteBuffer.allocate(13).order(ByteOrder.LITTLE_ENDIAN).put((byte)0).putInt(1).putInt(0).putInt(-1).array();}
                        default->throw new AssertionError("unrequested write/other provider operation "+op);
                    }
                }
                return answer;
        }
        @Override public void close()throws IOException{verify(Thread.currentThread()==owner,"provider release left its physical worker");trace("release");}
    }
    static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    interface Attempt{void run()throws Exception;}
    static void refused(Attempt action)throws Exception{try{action.run();}catch(IOException expected){return;}throw new AssertionError("unexpected provider admission");}
    static void budgetRefused(Attempt action,String reason)throws Exception{
        try{action.run();}catch(IOException expected){check(expected.getMessage().contains(reason),"wrong provider budget reason: "+expected);return;}
        throw new AssertionError("expected provider budget fault");
    }
    static ManagedProviderRealm.Edit nextPoi(SavedWorldStart save,Path journal,PluginHost host,int marker)throws IOException{
        var key=new Key(Kind.POI,POS);var row=save.readManagedProvider("local",ID,descriptor(TARGET),journal,host,List.of(key)).rows().getFirst();
        return new ManagedProviderRealm.Edit(key,row.revision(),Optional.of(new CalciteV1StorageSections.Value(
                ChunkSidecarNbt.write(new CompoundTag(Map.of("Sections",new CompoundTag(Map.of()),"marker",new IntTag(marker)))))));
    }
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
                var beforeProvider=Files.readAllLines(trace);
                check(beforeProvider.stream().filter(l->l.startsWith("open ")).count()==4&&beforeProvider.stream().filter(l->l.equals("release")).count()==4,"read-only owner releases");
                // One durable native frame for all three actual stores. Provider refuses the middle
                // record, takes two others, and forces them once at its one explicit batch flush.
                System.setProperty("calcite.test.provider.journal",journal.toString());
                var changedChunk=new LinkedHashMap<>(ChunkNbtDocument.read(payloads.get(0)).tag().children());changedChunk.put("LastUpdate",new LongTag(123));
                byte[] terrain=NbtCodec.writeNamed(new Named("",new CompoundTag(changedChunk)));
                byte[] poi=ChunkSidecarNbt.write(new CompoundTag(Map.of("Sections",new CompoundTag(Map.of()),"DataVersion",new IntTag(5141))));
                var edited=List.of(Optional.of(new CalciteV1StorageSections.Value(terrain)),Optional.<CalciteV1StorageSections.Value>empty(),Optional.of(new CalciteV1StorageSections.Value(poi)));
                var mutations=new ArrayList<ManagedProviderRealm.Edit>();
                for(var kind:Kind.values()){byte[] rev=new byte[16];Arrays.fill(rev,(byte)(kind.ordinal()+1));mutations.add(new ManagedProviderRealm.Edit(new Key(kind,POS),Optional.of(new Revision(rev)),edited.get(kind.ordinal())));}
                System.setProperty("calcite.test.provider.refuse","true");
                try(var save=SavedWorldStart.open(root)){
                    refused(()->save.writeManagedProvider("local",ID,descriptor(TARGET),journal,host,mutations));
                    refused(()->save.readManagedProvider("local",ID,descriptor(TARGET),journal,host,keys));
                }
                var journalFile=journal.resolve("journal-1.bin");byte[] frame=Files.readAllBytes(journalFile);var decoded=RescueJournalFrames.read(frame);
                check(decoded.problem()==null&&decoded.torn()==0&&decoded.batches().size()==1&&decoded.batches().getFirst().records().size()==3,"one durable shared provider frame");
                for(var record:decoded.batches().getFirst().records())check(record.kind()==5&&new String(record.payload(),0,32,java.nio.charset.StandardCharsets.US_ASCII).equals(WORLD),"native shared kind5 pin");
                byte[] firstRow=Files.readAllBytes(store.resolve("0.1.-2.dat")),middle=Files.readAllBytes(store.resolve("1.1.-2.dat")),last=Files.readAllBytes(store.resolve("2.1.-2.dat"));
                check(Arrays.equals(Arrays.copyOfRange(firstRow,16,firstRow.length),terrain)&&Arrays.equals(Arrays.copyOfRange(last,16,last.length),poi)
                        &&Arrays.equals(Arrays.copyOfRange(middle,16,middle.length),payloads.get(1)),"two accepted durable and refusal retained");
                var writtenTrace=Files.readAllLines(trace);check(writtenTrace.stream().filter(l->l.startsWith("write ")).count()==3&&writtenTrace.stream().filter(l->l.equals("flush 2")).count()==1,"one explicit provider flush for two accepted records");
                System.clearProperty("calcite.test.provider.refuse");host.unload("local",false);host.loadTrusted(jar);
                // Wrong revision with otherwise matching bytes refuses every mutation before one is lent.
                byte[] foreign=middle.clone();foreign[0]^=17;Files.write(store.resolve("1.1.-2.dat"),foreign);
                try(var save=SavedWorldStart.open(root)){refused(()->save.recoverManagedProvider("local",ID,descriptor(TARGET),journal,host));}
                Files.write(store.resolve("1.1.-2.dat"),middle);
                byte[] wrongBody=ByteBuffer.allocate(16+payloads.get(0).length).put(firstRow,0,16).put(payloads.get(0)).array();
                Files.write(store.resolve("0.1.-2.dat"),wrongBody);
                try(var save=SavedWorldStart.open(root)){refused(()->save.recoverManagedProvider("local",ID,descriptor(TARGET),journal,host));}
                Files.write(store.resolve("0.1.-2.dat"),firstRow);
                byte[] damaged=frame.clone();damaged[damaged.length-1]^=5;Files.write(journalFile,damaged);
                try(var save=SavedWorldStart.open(root)){refused(()->save.recoverManagedProvider("local",ID,descriptor(TARGET),journal,host));}
                Files.write(journalFile,frame);
                check(Files.readAllLines(trace).stream().filter(l->l.startsWith("write ")).count()==3,"foreign or damaged frame lent no writes");
                try(var save=SavedWorldStart.open(root)){
                    var recovered=save.recoverManagedProvider("local",ID,descriptor(TARGET),journal,host);
                    check(recovered.accepted()==1&&recovered.alreadyDurable()==2&&recovered.recovered(),"only refused record replayed");
                    check(Files.notExists(journalFile),"journal retired after cold exact confirmation");
                    var result=save.readManagedProvider("local",ID,descriptor(TARGET),journal,host,keys);
                    check(result.rows().get(0).payload().equals(edited.get(0))&&result.rows().get(1).revision().isPresent()&&result.rows().get(1).payload().isEmpty()&&result.rows().get(2).payload().equals(edited.get(2)),"cold tombstone and exact revised bodies");
                    var noops=new ArrayList<ManagedProviderRealm.Edit>();for(int i=0;i<3;i++)noops.add(new ManagedProviderRealm.Edit(result.rows().get(i).key(),result.rows().get(i).revision(),edited.get(i)));
                    check(save.writeManagedProvider("local",ID,descriptor(TARGET),journal,host,noops).unchanged()==3&&Files.notExists(journalFile),"unchanged batch not journaled");
                }
                check(Files.readAllLines(trace).stream().filter(l->l.startsWith("write ")).count()==4,"only one refused row reissued");
                // Actual provider worker I/O wait survives the old 2s wall bound while its CPU
                // remains short. A busy loop still faults at 500ms measured CPU, leaving journal.
                host.unload("local",false);host.loadTrusted(jar);
                try(var save=SavedWorldStart.open(root)){
                    var edit=nextPoi(save,journal,host,101);System.setProperty("calcite.test.provider.slowFlush","2200");long began=System.nanoTime();
                    check(save.writeManagedProvider("local",ID,descriptor(TARGET),journal,host,List.of(edit)).accepted()==1,"ordinary slow physical sync must pass");
                    check(System.nanoTime()-began>=2_100_000_000L&&Files.notExists(journalFile),"slow disk survived raw ordinary wall floor");
                    System.clearProperty("calcite.test.provider.slowFlush");edit=nextPoi(save,journal,host,102);
                    System.setProperty("calcite.test.provider.cpuFlush","700");var cpuEdit=edit;
                    budgetRefused(()->save.writeManagedProvider("local",ID,descriptor(TARGET),journal,host,List.of(cpuEdit)),"provider CPU budget exceeded");
                    System.clearProperty("calcite.test.provider.cpuFlush");check(Files.exists(journalFile),"CPU fault keeps named durable journal");
                    System.setProperty("calcite.test.provider.slowFlush","2200");
                    check(save.recoverManagedProvider("local",ID,descriptor(TARGET),journal,host).accepted()==1,"cold recovery has native longer budget despite prior fault");
                    System.clearProperty("calcite.test.provider.slowFlush");edit=nextPoi(save,journal,host,103);var shortEdit=edit;
                    System.setProperty("calcite.test.provider.slowFlush","2600");System.setProperty("calcite.test.provider.ignoreOnce","true");began=System.nanoTime();
                    budgetRefused(()->save.writeManagedProvider("local",ID,descriptor(TARGET),journal,host,List.of(shortEdit)),"provider wall budget exceeded");
                    check(System.nanoTime()-began>=2_100_000_000L&&Files.exists(journalFile),"fault-window 2s guard waits out ignored interruption and keeps journal");
                    System.clearProperty("calcite.test.provider.slowFlush");System.clearProperty("calcite.test.provider.ignoreOnce");
                    var recovered=save.recoverManagedProvider("local",ID,descriptor(TARGET),journal,host);
                    check(recovered.accepted()==0&&recovered.alreadyDurable()==1,"late physical flush was not replayed or released prematurely");
                }
                host.unload("local",false);host.loadTrusted(jar);
                try(var save=SavedWorldStart.open(root)){
                    var edit=nextPoi(save,journal,host,104);System.setProperty("calcite.test.provider.slowFlush","10500");long began=System.nanoTime();
                    budgetRefused(()->save.writeManagedProvider("local",ID,descriptor(TARGET),journal,host,List.of(edit)),"provider wall budget exceeded");
                    check(System.nanoTime()-began>=9_800_000_000L&&Files.exists(journalFile),"healthy ordinary 10s wall backstop");
                    System.clearProperty("calcite.test.provider.slowFlush");check(save.recoverManagedProvider("local",ID,descriptor(TARGET),journal,host).accepted()==1,"ordinary timeout recovery");
                }
                host.unload("local",false);host.loadTrusted(jar);
                // A real leased saver wakes on its own even with nobody calling the API. Newest
                // packed data overlays older refused journal revisions without dropping that journal.
                try(var save=SavedWorldStart.open(root);var queue=save.openManagedProviderQueue("local",ID,descriptor(TARGET),journal,host)){
                    var entity=new Key(Kind.ENTITIES,POS);var initial=queue.read(entity);
                    byte[] early=ChunkSidecarNbt.write(new CompoundTag(Map.of("Position",new IntArrayTag(new int[]{1,-2}),"Entities",new ListTag(0,List.of()),"marker",new IntTag(201))));
                    byte[] ignored=ChunkSidecarNbt.write(new CompoundTag(Map.of("Position",new IntArrayTag(new int[]{1,-2}),"Entities",new ListTag(0,List.of()),"marker",new IntTag(202))));
                    byte[] newest=ChunkSidecarNbt.write(new CompoundTag(Map.of("Position",new IntArrayTag(new int[]{1,-2}),"Entities",new ListTag(0,List.of()),"marker",new IntTag(203),"packed",new ByteArrayTag(new byte[1<<20]))));
                    System.setProperty("calcite.test.provider.refuse","true");
                    check(queue.offer(List.of(new ManagedProviderRealm.Edit(entity,initial.row().revision(),Optional.of(new CalciteV1StorageSections.Value(early))))).stage()==ManagedProviderSaveQueue.Stage.JOURNALED,"provider refused and journal owns exact older body");
                    var recorded=queue.read(entity);check(recorded.stage()==ManagedProviderSaveQueue.Stage.JOURNALED&&Arrays.equals(recorded.row().payload().orElseThrow().bytes(),early),"journal overlay read");
                    var heldBase=recorded.row().revision();
                    check(queue.offer(List.of(new ManagedProviderRealm.Edit(entity,heldBase,Optional.of(new CalciteV1StorageSections.Value(ignored))))).stage()==ManagedProviderSaveQueue.Stage.PACKED_ASIDE,"newer aside admitted");
                    check(queue.offer(List.of(new ManagedProviderRealm.Edit(entity,heldBase,Optional.of(new CalciteV1StorageSections.Value(newest))))).stage()==ManagedProviderSaveQueue.Stage.PACKED_ASIDE,"newest aside replaces FIFO slot");
                    var poiKey=new Key(Kind.POI,POS);var poiCurrent=queue.read(poiKey);
                    byte[] queuedPoi=ChunkSidecarNbt.write(new CompoundTag(Map.of("Sections",new CompoundTag(Map.of()),"marker",new IntTag(204))));
                    queue.offer(List.of(new ManagedProviderRealm.Edit(poiKey,poiCurrent.row().revision(),Optional.of(new CalciteV1StorageSections.Value(queuedPoi)))));
                    var terrainKey=new Key(Kind.CHUNK,POS);var terrainCurrent=queue.read(terrainKey);
                    var terrainFields=new LinkedHashMap<>(ChunkNbtDocument.read(terrainCurrent.row().payload().orElseThrow().bytes()).tag().children());terrainFields.put("LastUpdate",new LongTag(1));
                    byte[] older=ChunkSidecarNbt.write(new CompoundTag(terrainFields));
                    refused(()->queue.offer(List.of(new ManagedProviderRealm.Edit(terrainKey,terrainCurrent.row().revision(),Optional.of(new CalciteV1StorageSections.Value(older))))));
                    var visible=queue.read(entity);var status=queue.status();
                    check(visible.stage()==ManagedProviderSaveQueue.Stage.PACKED_ASIDE&&Arrays.equals(visible.row().payload().orElseThrow().bytes(),newest)
                            &&status.journaled()==1&&status.aside()==2&&status.packedBytes()<20_000,"real compressed newest overlay and quota accounting");
                    refused(()->queue.flush());refused(()->save.close());
                    check(!queue.status().closed()&&Files.exists(journalFile),"flush/close refused without letting go of lease or journal");
                    int before=Files.readAllLines(trace).size();System.clearProperty("calcite.test.provider.refuse");
                    long deadline=System.nanoTime()+8_000_000_000L;
                    for(;;){var state=queue.status();if(state.journaled()==0&&state.aside()==0&&state.completedPasses()>0)break;
                        if(System.nanoTime()-deadline>=0)throw new AssertionError("automatic provider saver did not drain: "+state);Thread.sleep(50);}
                    var after=queue.read(entity);check(after.stage()==ManagedProviderSaveQueue.Stage.PHYSICAL&&Arrays.equals(after.row().payload().orElseThrow().bytes(),newest)
                            &&Arrays.equals(queue.read(poiKey).row().payload().orElseThrow().bytes(),queuedPoi)&&Files.notExists(journalFile),"automatic actual provider retry and aside durability");
                    var drained=Files.readAllLines(trace).subList(before,Files.readAllLines(trace).size());
                    var digest=java.security.MessageDigest.getInstance("SHA-256");String oldDigest=HexFormat.of().formatHex(digest.digest(ignored)),latestDigest=HexFormat.of().formatHex(digest.digest(newest));
                    check(drained.contains("take 1 "+latestDigest)&&!drained.contains("take 1 "+oldDigest),"only newest packed save was lent");
                    System.out.println("provider queued retry: "+status.journaled()+" journaled + "+status.aside()+" newest aside, "+status.packedBytes()+" packed bytes for "+newest.length+"+"+queuedPoi.length+" raw bytes; automatic physical drain, no old-aside write");
                }
                // Native adaptive checkpoint: per-kind starts at one, then real measured preparation
                // and provider give determine the next batch independently of journal force/flush.
                System.setProperty("calcite.test.provider.traceFrames","true");
                try(var save=SavedWorldStart.open(root);var queue=save.openManagedProviderQueue("local",ID,descriptor(TARGET),journal,host)){
                    var batch=new ArrayList<ManagedProviderRealm.Edit>();
                    for(int x=10;x<16;x++)batch.add(new ManagedProviderRealm.Edit(new Key(Kind.POI,new Position(x,-2)),Optional.empty(),Optional.of(new CalciteV1StorageSections.Value(
                            ChunkSidecarNbt.write(new CompoundTag(Map.of("Sections",new CompoundTag(Map.of()),"marker",new IntTag(x))))))));
                    int before=Files.readAllLines(trace).size();System.setProperty("calcite.test.provider.slowWrite","105");
                    check(queue.offer(batch).stage()==ManagedProviderSaveQueue.Stage.PHYSICAL,"ordinary adaptive checkpoint durably accepted");
                    System.clearProperty("calcite.test.provider.slowWrite");var logs=Files.readAllLines(trace);var pass=logs.subList(before,logs.size());
                    var frames=pass.stream().filter(l->l.startsWith("frame ")).toList();
                    check(frames.size()==6&&frames.getFirst().equals("frame 1 key 10")&&frames.stream().map(l->l.split(" ")[1]).distinct().count()<6
                            &&pass.stream().filter(l->l.equals("flush 6")).count()==1&&Files.notExists(journalFile),"adaptive native group frames with one final physical flush");
                    check(queue.checkpointLimits().get(Kind.POI)==2&&!queue.checkpointLimits().containsKey(Kind.CHUNK),"measured slow provider group next limit 2, independent kind");
                    System.out.println("adaptive slow checkpoint frames: "+frames+"; one Flush(6), next="+queue.checkpointLimits());
                    var fast=new ArrayList<ManagedProviderRealm.Edit>();for(int x=16;x<22;x++)fast.add(new ManagedProviderRealm.Edit(new Key(Kind.POI,new Position(x,-2)),Optional.empty(),batch.getFirst().payload()));
                    before=logs.size();check(queue.offer(fast).stage()==ManagedProviderSaveQueue.Stage.PHYSICAL,"fast checkpoint accepted");
                    logs=Files.readAllLines(trace);pass=logs.subList(before,logs.size());frames=pass.stream().filter(l->l.startsWith("frame ")).toList();
                    check(frames.size()==6&&frames.get(0).startsWith("frame 1 ")&&frames.get(1).startsWith("frame 1 ")
                            &&frames.get(2).startsWith("frame 2 ")&&frames.getLast().startsWith("frame 2 ")&&pass.stream().filter(l->l.equals("flush 6")).count()==1,
                            "adaptive fast checkpoint grew next group and no per-record flush");
                    System.out.println("adaptive fast checkpoint frames: "+frames+"; one Flush(6), next="+queue.checkpointLimits());
                }
                // One refused record across several native frames, then cold retry. A complete
                // corrupted later frame is refused, a strict incomplete append after all complete
                // durable frames is retained and ignored by recovery (no unjournaled provider call).
                try(var save=SavedWorldStart.open(root);var queue=save.openManagedProviderQueue("local",ID,descriptor(TARGET),journal,host)){
                    var edits=new ArrayList<ManagedProviderRealm.Edit>();for(int x=22;x<28;x++)edits.add(new ManagedProviderRealm.Edit(new Key(Kind.POI,new Position(x,-2)),Optional.empty(),Optional.of(new CalciteV1StorageSections.Value(
                            ChunkSidecarNbt.write(new CompoundTag(Map.of("Sections",new CompoundTag(Map.of()),"marker",new IntTag(x))))))));
                    System.setProperty("calcite.test.provider.slowWrite","105");System.setProperty("calcite.test.provider.refuseX","23");
                    check(queue.offer(edits).stage()==ManagedProviderSaveQueue.Stage.JOURNALED,"normal refusal keeps complete adaptive frames");
                    System.clearProperty("calcite.test.provider.slowWrite");byte[] complete=Files.readAllBytes(journalFile);var read=RescueJournalFrames.read(complete);
                    check(read.problem()==null&&read.torn()==0&&read.batches().size()>1&&read.batches().stream().mapToInt(b->b.records().size()).sum()==6,"native shared checkpoint journal has multiple complete frames");
                    byte[] damagedTail=complete.clone();damagedTail[damagedTail.length-1]^=7;Files.write(journalFile,damagedTail);refused(()->queue.flush());Files.write(journalFile,complete);
                    byte[] incomplete=Arrays.copyOf(RescueJournalFrames.frame(new RescueJournalFrames.Batch(read.batches().size()+1L,0,
                            List.of(new RescueJournalFrames.Record(5,0,"dimensions/local/realm/poi/c.99.-2.chunk",new byte[100])))),12);
                    Files.write(journalFile,incomplete,StandardOpenOption.APPEND);System.clearProperty("calcite.test.provider.refuseX");
                    queue.flush();check(queue.status().journaled()==0&&Files.notExists(journalFile),"strict torn append recovered all complete frames only");
                    for(var edit:edits)check(queue.read(edit.key()).row().payload().equals(edit.payload()),"exact multi-frame provider recovery row");
                    check(queue.read(new Key(Kind.POI,new Position(99,-2))).row().revision().isEmpty(),"incomplete append did not create a record");
                    System.out.println("adaptive multi-frame recovery: "+read.batches().size()+" complete frames, 6 exact records, one incomplete tail refused as mutation");
                }
                // A provider instance fault between frames retains only the exact synced prefix;
                // the still-unwritten suffix stays packed on the same actual local queue, and
                // the next ordinary retry begins sizing from one again.
                try(var save=SavedWorldStart.open(root);var queue=save.openManagedProviderQueue("local",ID,descriptor(TARGET),journal,host)){
                    var edits=new ArrayList<ManagedProviderRealm.Edit>();for(int x=28;x<34;x++)edits.add(new ManagedProviderRealm.Edit(new Key(Kind.POI,new Position(x,-2)),Optional.empty(),Optional.of(new CalciteV1StorageSections.Value(
                            ChunkSidecarNbt.write(new CompoundTag(Map.of("Sections",new CompoundTag(Map.of()),"marker",new IntTag(x))))))));
                    System.setProperty("calcite.test.provider.slowWrite","105");System.setProperty("calcite.test.provider.faultX","29");
                    check(queue.offer(edits).stage()==ManagedProviderSaveQueue.Stage.PACKED_ASIDE,"checkpoint instance fault retained unsynced suffix");
                    var status=queue.status();check(status.journaled()==3&&status.aside()==3&&queue.checkpointLimits().get(Kind.POI)==1,"exact two frames plus packed suffix and fault resets batch");
                    System.clearProperty("calcite.test.provider.slowWrite");System.clearProperty("calcite.test.provider.faultX");
                    long deadline=System.nanoTime()+6_000_000_000L;
                    while(queue.status().journaled()!=0||queue.status().aside()!=0){if(System.nanoTime()-deadline>=0)throw new AssertionError("checkpoint suffix recovery failed: "+queue.status());Thread.sleep(50);}
                    for(var edit:edits)check(queue.read(edit.key()).row().payload().equals(edit.payload()),"faulted checkpoint complete cold row");
                    System.out.println("adaptive instance fault: 3 exact rows in 2 synced frames, 3 latest packed suffix, reset to 1, all 6 durable after automatic retry");
                }
                System.clearProperty("calcite.test.provider.traceFrames");
                host.unload("local",false);
                try(var save=SavedWorldStart.open(root)){refused(()->save.readManagedProvider("local",ID,descriptor(TARGET),journal,host,keys));}
            }
            var lines=Files.readAllLines(trace);check(Files.readString(pin).equals(pinText)&&lines.stream().filter(l->l.startsWith("open ")).count()==lines.stream().filter(l->l.equals("release")).count(),"pin and released all provider owners");
            System.out.println("managed provider: real physical 3-family batch/recovery; 2.2s healthy sync, 500ms CPU cutoff, 2s recent-fault wall and late durable verification, 30s/120s recovery profile, actual 10s wall cutoff; no early lease release");
        }finally{try(var files=Files.walk(temp)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
