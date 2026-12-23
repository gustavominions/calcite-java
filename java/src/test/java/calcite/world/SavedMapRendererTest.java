package calcite.world;

import calcite.ServerMain;
import calcite.wire.NbtCodec.*;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import javax.imageio.ImageIO;

public final class SavedMapRendererTest {
    private static final int AIR=0,DIRT=1,GRASS=2;
    static StringTag id(String key){return new StringTag("minecraft:"+key);}
    @FunctionalInterface interface Values {int at(int x,int y,int z);}
    static CompoundTag grid(List<Tag> names,int least,int each,Values values){
        var m=new LinkedHashMap<String,Tag>();
        m.put("palette",new ListTag(names.getFirst().type(),names));
        if(names.size()>1){
            int n=16/each;
            var bits=new BitStorage(Math.max(least,32-Integer.numberOfLeadingZeros(names.size()-1)),n*n*n);
            for(int i=0;i<bits.capacity();i++)bits.set(i,values.at(i%n,i/(n*n),i/n%n));
            m.put("data",new LongArrayTag(bits.words()));
        }
        return new CompoundTag(m);
    }
    static CompoundTag all(String name){return grid(List.of(id(name)),4,1,(x,y,z)->0);}
    static CompoundTag layer(int y,CompoundTag blocks,CompoundTag biomes){
        return new CompoundTag(Map.of("Y",new ByteTag((byte)y),"block_states",blocks,"biomes",biomes));
    }
    static int land(int x,int z){return 70+(z&7)-((x>>3)&3);}
    static ChunkNbtDocument hills(ChunkPos p){
        var blocks=grid(List.of(id("air"),id("dirt"),id("grass_block")),4,1,(x,y,z)->{
            int top=land(p.x()*16+x,p.z()*16+z)-64;
            return y<top?DIRT:y==top?GRASS:AIR;
        });
        var biomes=grid(List.of(id("plains"),id("forest")),1,1,(x,y,z)->x<8?0:1);
        return doc(p,List.of(layer(4,blocks,biomes)),"minecraft:full",ChunkNbtDocument.DATA_VERSION_26_4_1);
    }
    static ChunkNbtDocument doc(ChunkPos p,List<Tag> sections,String status,int version){
        var c=ChunkNbtDocument.createFull(p,0);var fields=new LinkedHashMap<>(c.tag().children());
        fields.put("status",new StringTag(status));fields.put("DataVersion",new IntTag(version));fields.put("sections",new ListTag(10,sections));
        return c.withTag(new CompoundTag(fields));
    }
    static ChunkNbtDocument historical(ChunkPos pos,boolean older){
        java.util.function.Function<String,Tag> state=name->older?new CompoundTag(Map.of("Name",id(name))):id(name);
        var blocks=grid(List.of(state.apply("dirt"),state.apply(older?"grass":"short_grass"),state.apply("air")),4,1,
                (x,y,z)->y<3+(x+z)/4?0:y==3+(x+z)/4?1:2);
        var biomes=grid(List.of(id("plains"),id("desert")),1,older?4:1,(x,y,z)->
                older?x>=2&&y>=2&&z>=1?1:0:x>=8&&y>=8&&z>=4?1:0);
        var doc=doc(pos,List.of(layer(4,blocks,biomes)),"minecraft:full",older?2860:5141);
        if(!older)return doc;
        var fields=new LinkedHashMap<>(doc.tag().children());
        fields.remove("status");fields.put("Status",id("full"));
        return doc.withTag(new CompoundTag(fields));
    }
    static ChunkNbtDocument malformed(ChunkPos pos){
        var doc=doc(pos,List.of(),"minecraft:full",2730);
        var body=new LinkedHashMap<String,Tag>();
        body.put("xPos",new IntTag(pos.x()));body.put("zPos",new IntTag(pos.z()));
        body.put("Status",id("full"));body.put("Sections",new ListTag(3,List.of(new IntTag(1))));
        return doc.withTag(new CompoundTag(Map.of("DataVersion",new IntTag(2730),"Level",new CompoundTag(body),
                "xPos",new IntTag(pos.x()),"zPos",new IntTag(pos.z()))));
    }
    static ChunkNbtDocument numbered(ChunkPos pos,boolean lit,boolean populated,boolean version,boolean beds){
        byte[] blocks=new byte[4096],data=new byte[2048],biomes=new byte[256];
        for(int i=0;i<4096;i++){
            int x=i&15,y=i>>8,z=i>>4&15,top=3+(x+z)/4;
            blocks[i]=(byte)(beds?(y==0?26:0):y<top?3:y==top?31:0);
            if(!beds&&y==top)data[i/2]|=(byte)(1<<((i&1)*4));
        }
        for(int i=0;i<256;i++)biomes[i]=(byte)((i&15)>=8&&(i>>4)>=4?2:1);
        var body=new LinkedHashMap<String,Tag>();
        body.put("xPos",new IntTag(pos.x()));body.put("zPos",new IntTag(pos.z()));
        if(populated)body.put("TerrainPopulated",new ByteTag((byte)1));
        body.put("LightPopulated",new ByteTag((byte)(lit?1:0)));
        body.put("Biomes",new ByteArrayTag(biomes));
        body.put("Sections",new ListTag(10,List.of(new CompoundTag(Map.of("Y",new ByteTag((byte)4),
                "Blocks",new ByteArrayTag(blocks),"Data",new ByteArrayTag(data))))));
        var be=new CompoundTag(Map.of("id",id(beds?"bed":"furnace"),"x",new IntTag(pos.x()*16+(beds?6:0)),
                "y",new IntTag(64),"z",new IntTag(pos.z()*16+(beds?9:0)),
                beds?"color":"RecipesUsedSize",new IntTag(beds?11:Integer.MAX_VALUE)));
        body.put("TileEntities",new ListTag(10,List.of(be)));
        var root=new LinkedHashMap<String,Tag>();
        root.put("xPos",new IntTag(pos.x()));root.put("zPos",new IntTag(pos.z()));
        if(version)root.put("DataVersion",new IntTag(1343));
        root.put("Level",new CompoundTag(body));
        return ChunkNbtDocument.createFull(pos,0).withTag(new CompoundTag(root));
    }
    static ChunkNbtDocument packed(ChunkPos pos,int words,int count){
        var sections=new ArrayList<Tag>();
        for(int y=0;y<count;y++)sections.add(new CompoundTag(Map.of("Y",new ByteTag((byte)y),
                "Palette",new ListTag(10,List.of(new CompoundTag(Map.of("Name",id("stone"))),
                    new CompoundTag(Map.of("Name",id("dirt"))))),"BlockStates", new LongArrayTag(new long[words]))));
        var level=new CompoundTag(Map.of("xPos",new IntTag(pos.x()),"zPos",new IntTag(pos.z()),
                "Status",new StringTag("full"),"Sections",new ListTag(10,sections),"Biomes",new IntArrayTag(new int[1024])));
        return ChunkNbtDocument.createFull(pos,0).withTag(new CompoundTag(Map.of("DataVersion",new IntTag(2230),
                "Level",level,"xPos",new IntTag(pos.x()),"zPos",new IntTag(pos.z()))));
    }
    static void olderWorld(Path root)throws IOException{
        Path folder=root.resolve("legacy/region");
        save(folder,numbered(new ChunkPos(0,0),true,true,true,false));
        save(folder,numbered(new ChunkPos(1,0),false,true,true,false));
        save(folder,numbered(new ChunkPos(2,0),true,false,true,false));
        save(folder,numbered(new ChunkPos(3,0),true,true,false,false));
        save(folder,numbered(new ChunkPos(4,0),true,true,true,true));
        save(folder,packed(new ChunkPos(5,0),256,1));
        save(folder,packed(new ChunkPos(6,0),1920,1));
        save(folder,packed(new ChunkPos(7,0),256,257));
        var below=historical(new ChunkPos(8,0),true);
        var fields=new LinkedHashMap<>(below.tag().children());
        fields.put("Status",id("empty"));
        fields.put("below_zero_retrogen",new CompoundTag(Map.of("target_status",id("heightmaps"))));
        save(folder,below.withTag(new CompoundTag(fields)));
        var before=capture(root.resolve("legacy"));
        for(var view:SavedMapRenderer.View.values()){
            var map=SavedMapRenderer.draw(folder,view,null,1);
            assert map.chunks()==6&&map.unreadable()==2:map;
            for(int z=0;z<16;z++)for(int x=0;x<16;x++){
                int y=3+(x+z)/4,rise=z==0?0:y-(3+(x+z-1)/4);
                int expected=switch(view){
                    case BLOCKS->SavedMapColors.slope(0x3F7F2B,rise);
                    case BIOMES->x>=8&&z>=4?0xF0C850:0x90B65A;
                    case HEIGHTS->SavedMapColors.height(y+64);
                };
                for(int left:new int[]{0,16,48})assert pixel(map.image(),left+x,z)==rgb(expected):
                        "legacy "+view+" at "+(x+left)+","+z+" got "+Integer.toHexString(pixel(map.image(),left+x,z));
                for(int left:new int[]{32,96,112})assert pixel(map.image(),left+x,z)==0;
                int retrogen=view==SavedMapRenderer.View.BIOMES?(x>=8&&z>=4&&y>=8?0xF0C850:0x90B65A):expected;
                assert pixel(map.image(),128+x,z)==rgb(retrogen);
                if(view==SavedMapRenderer.View.BLOCKS){
                    assert pixel(map.image(),64+x,z)==rgb(x==6&&z==9?0x36499F:0xA23430);
                    assert pixel(map.image(),80+x,z)==rgb(0x7C7E80);
                }
            }
        }
        assert capture(root.resolve("legacy")).equals(before);
    }
    static void heightBounds(Path root)throws IOException{
        Path folder=root.resolve("numeric/region");var p=new ChunkPos(0,0);
        var bottom=new CompoundTag(Map.of("Y",new DoubleTag(-1.0e300),"block_states",all("stone"),"biomes",all("plains")));
        var top=new CompoundTag(Map.of("Y",new DoubleTag(1.0e300),"block_states",all("grass_block"),"biomes",all("forest")));
        save(folder,doc(p,List.of(bottom,top),"minecraft:full",5141));
        var blocks=SavedMapRenderer.draw(folder,SavedMapRenderer.View.BLOCKS,null,1);
        var biome=SavedMapRenderer.draw(folder,SavedMapRenderer.View.BIOMES,null,1);
        var heights=SavedMapRenderer.draw(folder,SavedMapRenderer.View.HEIGHTS,null,1);
        assert blocks.chunks()==1&&pixel(blocks.image(),0,0)==rgb(0x74A83C);
        assert pixel(biome.image(),0,0)==rgb(0x2F7A35)&&pixel(heights.image(),0,0)==rgb(0xffffff);
    }
    static void cutStreams(Path root)throws IOException {
        Path folder=root.resolve("cut/region");
        try(var region=AnvilRegionFile.openFixture(folder,d->{ })){
            for(int i=0;i<10;i++){
                var p=new ChunkPos(i,0);
                if(i==6)continue; // external slot is written by the ordinary storage owner below.
                AnvilCompression codec=switch(i){
                    case 1,9->AnvilCompression.GZIP;case 3->AnvilCompression.LZ4;case 5->AnvilCompression.STORED;
                    default->AnvilCompression.DEFLATE;
                };
                byte[] packed=codec.compress(hills(p).bytes());
                packed=switch(i){
                    case 0->Arrays.copyOf(packed,packed.length-4); // complete root, no zlib trailer
                    case 1->{packed[packed.length-8]^=1;yield packed;} // gzip trailer CRC wrong
                    case 2->{packed[packed.length-1]^=1;yield packed;} // zlib checksum error
                    case 3->Arrays.copyOf(packed,packed.length-1); // LZ4 tail not complete
                    case 4->Arrays.copyOf(packed,packed.length/2); // cannot complete the root
                    case 5->Arrays.copyOf(packed,packed.length+3); // root ends before trailing bytes
                    case 9->Arrays.copyOf(packed,packed.length-4); // gzip trailer cut
                    default->packed;
                };
                var payload=java.nio.ByteBuffer.allocate(packed.length+1).put((byte)codec.id()).put(packed).array();
                region.writeFixture(p,payload);
            }
        }
        var large=hills(new ChunkPos(6,0));var fields=new LinkedHashMap<>(large.tag().children());
        fields.put("padding",new ByteArrayTag(new byte[1_100_000]));
        try(var region=AnvilRegionFile.open(folder,0,0,true)){
            large.withTag(new CompoundTag(fields)).writeTo(region,AnvilCompression.STORED,0);
        }
        assert Files.isRegularFile(folder.resolve("c.6.0.mcc"));
        // The native reader will not accept a truncated outer record, even when a root might be recoverable.
        Path r=folder.resolve("r.0.0.mca");
        try(var f=java.nio.channels.FileChannel.open(r,StandardOpenOption.READ,StandardOpenOption.WRITE)){
            var b=java.nio.ByteBuffer.allocate(4);assert f.read(b,7*4)==4;
            long pos=(long)(b.getInt(0)>>>8)*4096;
            b.clear();b.putInt(4096*256);b.flip();assert f.write(b,pos)==4;
        }
        var before=capture(root.resolve("cut"));
        try(var strict=AnvilRegionFile.openReadOnly(folder,0,0)){
            for(int i:new int[]{0,1,2,3,4,7,9}){
                try{strict.read(new ChunkPos(i,0));throw new AssertionError("strict loader accepted cut stream "+i);}
                catch(IOException expected){}
            }
            assert strict.read(new ChunkPos(8,0)).isPresent();
        }
        for(var view:SavedMapRenderer.View.values()){
            var map=SavedMapRenderer.draw(folder,view,null,1);
            assert map.chunks()==6&&map.unreadable()==4:map;
            for(int i=0;i<10;i++){
                boolean visible=i==0||i==1||i==5||i==6||i==8||i==9;
                for(int z=0;z<16;z++)for(int x=0;x<16;x++){
                    int global=i*16+x,y=land(global,z);
                    int color=switch(view){
                        case BLOCKS->z==0?0x74A83C:SavedMapColors.slope(0x74A83C,y-land(global,z-1));
                        case HEIGHTS->SavedMapColors.height(y);
                        case BIOMES->x<8?0x90B65A:0x2F7A35;
                    };
                    assert pixel(map.image(),global,z)==(visible?rgb(color):0):"cut "+i+","+x+","+z+","+view;
                }
            }
        }
        assert capture(root.resolve("cut")).equals(before);
    }
    static void journal(Path root,Path world,Path folder)throws IOException{
        Path dir=root.resolve("rescue/world");Files.createDirectories(dir);
        Path file=dir.resolve("journal-1.bin");
        byte[] start=RescueJournalFrames.fileStart(new RescueJournalFrames.Header("world",5141,"fixture","hash",0));
        byte[] unrelated=RescueJournalFrames.frame(new RescueJournalFrames.Batch(1,1,List.of(new RescueJournalFrames.Record(
                1,1,"dimensions/minecraft/the_end/region/c.0.0.chunk",new byte[2*1024*1024]))));
        byte[] target=RescueJournalFrames.frame(new RescueJournalFrames.Batch(2,2,List.of(new RescueJournalFrames.Record(
                1,2,"dimensions/minecraft/overworld/region/c.0.0.chunk",new byte[32]))));
        Files.write(file,start);Files.write(file,unrelated,StandardOpenOption.APPEND);
        assert !SavedMapHistory.hasJournalChunk(world,folder);
        Files.write(file,Arrays.copyOf(target,target.length-20),StandardOpenOption.APPEND);
        assert SavedMapHistory.hasJournalChunk(world,folder) : "complete key in torn final payload must still warn";
        byte[] before=Files.readAllBytes(file);
        assert SavedMapHistory.hasJournalChunk(world,folder)&&Arrays.equals(before,Files.readAllBytes(file));
        // Native hashed namespace for worlds below subfolders, without traversing unrelated rescue data.
        Path nested=root.resolve("saves/extra"),nestedRegion=nested.resolve("dimensions/minecraft/overworld/region");
        String encoded;
        try{encoded=HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                .digest("saves/extra".getBytes(java.nio.charset.StandardCharsets.UTF_8)));}
        catch(java.security.NoSuchAlgorithmException e){throw new AssertionError(e);}
        Path hashed=root.resolve("rescue-paths").resolve(encoded);
        Files.createDirectories(hashed);Files.write(hashed.resolve("journal-2.bin"),before);
        assert SavedMapHistory.hasJournalChunk(nested,nestedRegion);
    }
    static void save(Path folder,ChunkNbtDocument doc)throws IOException{
        var p=doc.position();
        try(var file=AnvilRegionFile.open(folder,p.regionX(),p.regionZ(),true)){doc.writeTo(file,AnvilCompression.DEFLATE,0);}
    }
    static Map<Path,java.nio.ByteBuffer> capture(Path root)throws IOException{
        var out=new HashMap<Path,java.nio.ByteBuffer>();
        try(var files=Files.walk(root)){for(var p:files.filter(Files::isRegularFile).toList())out.put(root.relativize(p),java.nio.ByteBuffer.wrap(Files.readAllBytes(p)));}
        return out;
    }
    static int pixel(BufferedImage image,int x,int z){return image.getRGB(x,z);}
    static int rgb(int rgb){return 0xff000000|rgb;}
    public static void main(String[] args)throws Exception{
        // Independently evaluated native integer interpolation, including rounding towards zero.
        assert SavedMapColors.slope(0x74A83C,1)==0x7CAD47;
        assert SavedMapColors.slope(0x74A83C,-3)==0x557B2C;
        assert SavedMapColors.water(0x3D6FD6,32)==0x1A2F5A;
        assert SavedMapColors.height(79)==0x71AC51;
        assert SavedMapColors.height(70)==0x4A8F44;
        Path root=Files.createTempDirectory("calcite-map-render");
        try{
            olderWorld(root);heightBounds(root);cutStreams(root);
            Path world=root.resolve("world"),folder=world.resolve("dimensions/minecraft/overworld/region");
            var positions=List.of(new ChunkPos(-1,-1),new ChunkPos(0,-1),new ChunkPos(-1,0),new ChunkPos(0,0));
            for(var p:positions)save(folder,hills(p));
            var plains=all("plains");
            save(folder,doc(new ChunkPos(1,0),List.of(layer(5,all("bedrock"),plains),layer(4,all("air"),plains),
                    layer(3,all("stone"),plains)),"minecraft:full",5141));
            save(folder,doc(new ChunkPos(2,0),List.of(layer(4,all("water"),plains),layer(3,all("water"),plains),
                    layer(2,all("stone"),plains)),"minecraft:full",5141));
            save(folder,doc(new ChunkPos(3,0),List.of(layer(4,all("air"),plains)),"minecraft:full",5141));
            save(folder,doc(new ChunkPos(4,0),List.of(layer(4,all("stone"),plains)),"minecraft:features",5141));
            save(folder,doc(new ChunkPos(5,0),List.of(layer(4,all("stone"),plains)),"minecraft:full",5142));
            save(folder,historical(new ChunkPos(6,0),true));
            save(folder,historical(new ChunkPos(8,0),false));
            save(folder,malformed(new ChunkPos(9,0)));
            journal(root,world,folder);
            save(folder,doc(new ChunkPos(7,0),List.of(layer(4,all("stone"),plains)),"minecraft:full",5141));
            // Different coordinates in a slot must not be drawn.
            try(var region=AnvilRegionFile.open(folder,0,0,true)){
                region.write(new ChunkPos(7,0),hills(new ChunkPos(8,0)).bytes(),AnvilCompression.DEFLATE,0);
            }
            var before=capture(world);
            var area=new SavedMapRenderer.Area(-16,-16,127,15);
            for(var view:SavedMapRenderer.View.values()){
                var map=SavedMapRenderer.draw(folder,view,area,1);
                assert map.chunks()==8&&map.newer()==1&&map.unreadable()==1:map;
                for(int z=-16;z<16;z++)for(int x=-16;x<16;x++){
                    int y=land(x,z),color=switch(view){
                        case BLOCKS -> z==-16?0x74A83C:SavedMapColors.slope(0x74A83C,y-land(x,z-1));
                        case HEIGHTS -> SavedMapColors.height(y);
                        case BIOMES -> (x&15)<8?0x90B65A:0x2F7A35;
                    };
                    assert pixel(map.image(),x+16,z+16)==rgb(color):x+","+z+","+view;
                }
                assert pixel(map.image(),32,16)==rgb(switch(view){
                    case BLOCKS->0x7C7E80;case HEIGHTS->SavedMapColors.height(63);case BIOMES->0x90B65A;
                });
                assert pixel(map.image(),48,16)==rgb(switch(view){
                    case BLOCKS->SavedMapColors.water(0x3D6FD6,32);case HEIGHTS->SavedMapColors.height(79);case BIOMES->0x90B65A;
                });
                assert pixel(map.image(),64,16)==(view==SavedMapRenderer.View.BIOMES?rgb(0x90B65A):0);
                assert pixel(map.image(),80,16)==0&&pixel(map.image(),96,16)==0&&pixel(map.image(),128,16)==0;
                var former=SavedMapRenderer.draw(folder,view,new SavedMapRenderer.Area(96,0,111,15),1);
                var current=SavedMapRenderer.draw(folder,view,new SavedMapRenderer.Area(128,0,143,15),1);
                assert former.chunks()==1&&current.chunks()==1;
                assert Arrays.equals(former.image().getRGB(0,0,16,16,null,0,16),current.image().getRGB(0,0,16,16,null,0,16))
                        : "1.18 to current map pixels differ in "+view;
                var invalid=SavedMapRenderer.draw(folder,view,new SavedMapRenderer.Area(144,0,159,15),1);
                assert invalid.chunks()==0&&invalid.unreadable()==1;
                var reduced=SavedMapRenderer.draw(folder,view,new SavedMapRenderer.Area(-11,-15,22,14),3).image();
                for(int z=0;z<reduced.getHeight();z++)for(int x=0;x<reduced.getWidth();x++)
                    assert pixel(reduced,x,z)==pixel(map.image(),5+3*x,1+3*z):"sample "+x+","+z+","+view;
                Path png=root.resolve(view.name()+".png");
                assert ServerMain.run(new String[]{"--render",world.toString(),"--view",view.name().toLowerCase(Locale.ROOT),
                    "--area","127,15,-16,-16","--out",png.toString()})==0;
                var written=ImageIO.read(png.toFile());assert Arrays.equals(map.image().getRGB(0,0,144,32,null,0,144),
                        written.getRGB(0,0,144,32,null,0,144));
            }
            assert capture(world).equals(before)&&!Files.exists(world.resolve("session.lock"));
            System.out.println("SavedMapRendererTest: real Anvil regions and all 3 PNG views, exact scale sampling across negative region boundaries, read-only source, historical palette and journal warning");
        }finally{try(var paths=Files.walk(root)){for(Path path:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(path);}}
    }
}
