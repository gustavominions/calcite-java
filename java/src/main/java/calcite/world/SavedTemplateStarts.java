package calcite.world;

import calcite.wire.NbtCodec.*;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.Set;

/** CAL-1778: canonical NBT of supported stock starts, as their piece loaders write them. */
final class SavedTemplateStarts {
    private static final Set<String> TEMPLATES=Set.of("iglu","nefos","ecp","wmp","shipwreck","orp","rupo");
    private SavedTemplateStarts(){}

    static ChunkNbtDocument reload(ChunkNbtDocument document,SavedTemplateGeometry geometry,OptionalLong seed) {
        var fields=document.tag().children();
        if(!(fields.get("structures") instanceof CompoundTag structures)
                ||!(structures.children().get("starts") instanceof CompoundTag starts))return document;
        LinkedHashMap<String,Tag> rebuilt=null;
        for(var e:starts.children().entrySet()){
            // Stay within the known stock starts, with their own canonical key.
            // Do not erase custom registry entries or an unresolved mixed start.
            if(!e.getKey().equals(SavedStructureIndex.stock(e.getKey()))
                    ||!(e.getValue() instanceof CompoundTag saved))continue;
            var next=start(e.getKey(),document.position(),saved,geometry,seed);
            // The fifteen newly recognized camp names may normalize
            // only a BB reconstructed from their actual bound authored
            // stock selected elements. An unbound/unknown, rewritten or
            // mixed source stays intact; no placement is authorized.
            if(newSavedCamp(e.getKey())&&!saved.equals(next)
                    &&(next==null||!geometry.stockCampBounds(e.getKey(),document.position(),saved,next)))continue;
            if(next==null){
                // Exact ordinary non-template native rejection is distinct
                // from an unavailable/unknown piece. Leave the entire latter
                // start untouched, as the existing source did.
                var diagnosed=definiteHandBuiltRejection(e.getKey(),document.position(),saved,geometry,seed);
                if(diagnosed==null)continue;
                next=diagnosed.remaining();
            }
            if(next!=null&&next.equals(saved))continue;
            if(rebuilt==null)rebuilt=new LinkedHashMap<>(starts.children());
            if(next==null)rebuilt.remove(e.getKey());
            else rebuilt.put(e.getKey(),next);
        }
        if(rebuilt==null)return document;
        var changed=new LinkedHashMap<>(structures.children());changed.put("starts",new CompoundTag(rebuilt));
        var root=new LinkedHashMap<>(fields);root.put("structures",new CompoundTag(changed));
        return document.withTag(new CompoundTag(root));
    }

    private static boolean newSavedCamp(String name){
        return name.startsWith("minecraft:abandoned_camp_")&&!Set.of(
                "minecraft:abandoned_camp_forest","minecraft:abandoned_camp_savanna",
                "minecraft:abandoned_camp_snowy_taiga").contains(name);
    }

    /** Exactly reproducible canonical native-loaded immutable stock jigsaw
     * start. Only the existing saved-piece loader reconstructs its box;
     * an unresolved or rewritten piece cannot become a physical receipt. */
    static java.util.Optional<StructureStarts.Start> exactStockJigsawStart(String name,ChunkPos at,CompoundTag saved,
                                                     SavedTemplateGeometry geometry,StockStructureTemplates templates,FeatureFacts facts){
        if(!name.equals(SavedStructureIndex.stock(name))||!geometry.stockJigsawStructure(name)
                ||!(saved.children().get("references") instanceof IntTag references)||references.value()<0
                ||!(saved.children().get("Children") instanceof ListTag children)||children.elementType()!=10
                ||children.elements().isEmpty())return java.util.Optional.empty();
        var pieces=new ArrayList<StructureStarts.Piece>();
        for(var value:children.elements()){
            if(!(value instanceof CompoundTag piece))return java.util.Optional.empty();
            var fields=piece.children();
            if(!new StringTag("minecraft:jigsaw").equals(fields.get("id"))
                    ||!geometry.stockJigsawElement(fields.get("pool_element"),templates,facts)
                    ||!(fields.get("BB") instanceof IntArrayTag bb)||bb.value().length!=6
                    ||!(fields.get("O") instanceof IntTag direction)||!(fields.get("GD") instanceof IntTag depth)
                    ||!(fields.get("ground_level_delta") instanceof IntTag delta)||Math.abs((long)delta.value())>4096
                    ||!(fields.get("junctions") instanceof ListTag junctions))return java.util.Optional.empty();
            int[] b=bb.value();
            if(b[0]<-30_000_000||b[3]>30_000_000||b[2]<-30_000_000||b[5]>30_000_000
                    ||b[1]<-2048||b[4]>2047||b[0]>b[3]||b[1]>b[4]||b[2]>b[5])return java.util.Optional.empty();
            for(var key:List.of("PosX","PosZ"))if(!(fields.get(key) instanceof IntTag pos)||Math.abs((long)pos.value())>30_000_000)return java.util.Optional.empty();
            if(!(fields.get("PosY") instanceof IntTag posY)||posY.value()<-2048||posY.value()>2047)return java.util.Optional.empty();
            for(var valueJ:junctions.elements()){
                if(!(valueJ instanceof CompoundTag j))return java.util.Optional.empty();
                for(var key:List.of("source_x","source_z","source_ground_y","delta_y")){
                    if(!(j.children().get(key) instanceof IntTag n)||Math.abs((long)n.value())>
                            (key.equals("source_x")||key.equals("source_z")?30_000_000:4096))return java.util.Optional.empty();
                }
            }
            var extra=new LinkedHashMap<>(fields);
            for(var key:List.of("id","BB","O","GD"))extra.remove(key);
            pieces.add(new StructureStarts.Piece("minecraft:jigsaw",new StructureStarts.Box(b[0],b[1],b[2],b[3],b[4],b[5]),
                    direction.value(),depth.value(),Map.copyOf(extra)));
        }
        var canonical=start(name,at,saved,geometry,OptionalLong.empty());
        if(!saved.equals(canonical))return java.util.Optional.empty();
        var result=new StructureStarts.Start(name,at.x(),at.z(),references.value(),List.copyOf(pieces));
        return result.tag().equals(saved)?java.util.Optional.of(result):java.util.Optional.empty();
    }

    /** Native canonical hand-built stronghold load in the retained old
     * shape lane. This receipt is read-only; no historical structure is
     * placed or re-generated. Its complete stock piece graph must have
     * the exact ordinary generator geometry and native saved fields. */
    static java.util.Optional<StructureStarts.Start> exactStockStrongholdStart(String name,ChunkPos at,
                                                     CompoundTag saved,SavedTemplateGeometry geometry){
        if(!geometry.stockStrongholdStructure(name)
                ||!(saved.children().get("references") instanceof IntTag references)||references.value()<0
                ||!(saved.children().get("Children") instanceof ListTag children)||children.elementType()!=10
                ||children.elements().isEmpty()||children.elements().size()>4096)return java.util.Optional.empty();
        var pieces=new ArrayList<StructureStarts.Piece>();
        int portals=0;
        for(var raw:children.elements()){
            if(!(raw instanceof CompoundTag piece))return java.util.Optional.empty();
            var fields=piece.children();
            if(!(fields.get("id") instanceof StringTag type)||!StrongholdPlacement.supports(type.value())
                    ||!(fields.get("BB") instanceof IntArrayTag bb)||bb.value().length!=6
                    ||!(fields.get("O") instanceof IntTag direction)||direction.value()<0||direction.value()>3
                    ||!(fields.get("GD") instanceof IntTag depth)||depth.value()<0||depth.value()>51)
                return java.util.Optional.empty();
            int[] b=bb.value();
            if(b[0]<-30_000_000||b[3]>30_000_000||b[2]<-30_000_000||b[5]>30_000_000
                    ||b[1]<-2048||b[4]>2047||b[0]>b[3]||b[1]>b[4]||b[2]>b[5])return java.util.Optional.empty();
            int x=b[3]-b[0]+1,z=b[5]-b[2]+1,dy=b[4]-b[1]+1;
            int w=(direction.value()&1)==0?x:z,d=(direction.value()&1)==0?z:x;
            if(!strongholdShape(type.value(),fields,w,dy,d))return java.util.Optional.empty();
            // A stock start's first stair is anchored to its containing
            // start chunk; children are produced within its bounded range.
            if(pieces.isEmpty()){
                if(!type.value().equals("minecraft:shstart")||depth.value()!=0
                        ||b[0]!=(at.x()<<4)+2||b[2]!=(at.z()<<4)+2
                        ||!new ByteTag((byte)1).equals(fields.get("Source")))return java.util.Optional.empty();
            }else{
                if(type.value().equals("minecraft:shstart")||depth.value()==0
                        ||Math.abs((long)b[0]-((at.x()<<4)+2))>128
                        ||Math.abs((long)b[3]-((at.x()<<4)+2))>128
                        ||Math.abs((long)b[2]-((at.z()<<4)+2))>128
                        ||Math.abs((long)b[5]-((at.z()<<4)+2))>128)return java.util.Optional.empty();
            }
            if(type.value().equals("minecraft:shpr"))portals++;
            var extra=new LinkedHashMap<>(fields);
            for(var key:List.of("id","BB","O","GD"))extra.remove(key);
            pieces.add(new StructureStarts.Piece(type.value(),box(b),direction.value(),depth.value(),Map.copyOf(extra)));
        }
        if(portals!=1||!saved.equals(start(name,at,saved,geometry,OptionalLong.empty())))return java.util.Optional.empty();
        var result=new StructureStarts.Start(name,at.x(),at.z(),references.value(),List.copyOf(pieces));
        return result.tag().equals(saved)?java.util.Optional.of(result):java.util.Optional.empty();
    }

    private static boolean strongholdShape(String id,Map<String,Tag> fields,int w,int h,int d){
        return switch(id){
            case "minecraft:shs","minecraft:shcc" -> w==5&&h==5&&d==7;
            case "minecraft:shph" -> w==9&&h==5&&d==11;
            case "minecraft:shlt","minecraft:shrt" -> w==5&&h==5&&d==5;
            case "minecraft:shrc" -> w==11&&h==7&&d==11&&fields.get("Type") instanceof IntTag type
                    &&type.value()>=0&&type.value()<5;
            case "minecraft:shssd" -> w==5&&h==11&&d==8;
            case "minecraft:shsd" -> w==5&&h==11&&d==5&&new ByteTag((byte)0).equals(fields.get("Source"));
            case "minecraft:shstart" -> w==5&&h==11&&d==5;
            case "minecraft:sh5c" -> w==10&&h==9&&d==11;
            case "minecraft:shli" -> w==14&&d==15&&(h==11&&new ByteTag((byte)1).equals(fields.get("Tall"))
                    ||h==6&&new ByteTag((byte)0).equals(fields.get("Tall")));
            case "minecraft:shpr" -> w==11&&h==8&&d==16&&new StringTag("OPENING").equals(fields.get("EntryDoor"));
            case "minecraft:shfc" -> w==5&&h==5&&d>=2&&d<=3&&new IntTag(d).equals(fields.get("Steps"))
                    &&new StringTag("OPENING").equals(fields.get("EntryDoor"));
            default -> false;
        };
    }

    /** Complete canonical retained stock mineshafts, including the native
     * post-placement corridor flags and room entrance boxes. No old piece
     * is re-placed; this is only a receipt for the terminal source. */
    static java.util.Optional<StructureStarts.Start> exactStockMineshaftStart(String name,ChunkPos at,
                                                     CompoundTag saved,SavedTemplateGeometry geometry){
        int type=geometry.stockMineshaftType(name);
        if(type<0||!(saved.children().get("references") instanceof IntTag references)||references.value()<0
                ||!(saved.children().get("Children") instanceof ListTag children)||children.elementType()!=10
                ||children.elements().isEmpty()||children.elements().size()>4096)return java.util.Optional.empty();
        var pieces=new ArrayList<StructureStarts.Piece>();
        int anchorX=(at.x()<<4)+2,anchorZ=(at.z()<<4)+2;
        for(var item:children.elements()){
            if(!(item instanceof CompoundTag piece))return java.util.Optional.empty();
            var fields=piece.children();
            if(!(fields.get("id") instanceof StringTag id)||!new IntTag(type).equals(fields.get("MST"))
                    ||!(fields.get("BB") instanceof IntArrayTag bb)||bb.value().length!=6
                    ||!(fields.get("O") instanceof IntTag direction)||direction.value()<-1||direction.value()>3
                    ||!(fields.get("GD") instanceof IntTag depth)||depth.value()<0||depth.value()>9)
                return java.util.Optional.empty();
            int[] b=bb.value();
            if(b[0]<-30_000_000||b[3]>30_000_000||b[2]<-30_000_000||b[5]>30_000_000
                    ||b[1]<-2048||b[4]>2047||b[0]>b[3]||b[1]>b[4]||b[2]>b[5]
                    ||Math.abs((long)b[0]-anchorX)>100||Math.abs((long)b[3]-anchorX)>100
                    ||Math.abs((long)b[2]-anchorZ)>100||Math.abs((long)b[5]-anchorZ)>100)return java.util.Optional.empty();
            int x=b[3]-b[0]+1,z=b[5]-b[2]+1,h=b[4]-b[1]+1;
            int d=direction.value(),w=(d&1)==0?x:z,len=(d&1)==0?z:x;
            boolean valid;
            switch(id.value()){
                case "minecraft:msroom" -> valid=pieces.isEmpty()&&d==-1&&depth.value()==0
                        &&b[0]==anchorX&&b[2]==anchorZ&&x>=8&&x<=13&&z>=8&&z<=13&&h>=5&&h<=10
                        &&validMineshaftEntrances(b,fields.get("Entrances"));
                case "minecraft:mscorridor" -> valid=!pieces.isEmpty()&&depth.value()>0&&d>=0&&w==3&&h==3
                        &&fields.get("Num") instanceof IntTag n&&n.value()>=1&&n.value()<=4&&len==n.value()*5
                        &&!(flag(fields,"hr")&&flag(fields,"sc"))&&(!flag(fields,"hps")||flag(fields,"sc"));
                case "minecraft:mscrossing" -> valid=!pieces.isEmpty()&&depth.value()>0&&d==-1&&x==5&&z==5
                        &&(h==3&&!flag(fields,"tf")||h==7&&flag(fields,"tf"))
                        &&fields.get("D") instanceof ByteTag facing&&facing.value()>=0&&facing.value()<=3;
                case "minecraft:msstairs" -> valid=!pieces.isEmpty()&&depth.value()>0&&d>=0&&w==3&&h==8&&len==9;
                default -> valid=false;
            }
            if(!valid)return java.util.Optional.empty();
            var extra=new LinkedHashMap<>(fields);
            for(var key:List.of("id","BB","O","GD"))extra.remove(key);
            pieces.add(new StructureStarts.Piece(id.value(),box(b),d,depth.value(),Map.copyOf(extra)));
        }
        if(!saved.equals(start(name,at,saved,geometry,OptionalLong.empty())))return java.util.Optional.empty();
        var result=new StructureStarts.Start(name,at.x(),at.z(),references.value(),List.copyOf(pieces));
        return result.tag().equals(saved)?java.util.Optional.of(result):java.util.Optional.empty();
    }

    private static boolean flag(Map<String,Tag> fields,String key){return new ByteTag((byte)1).equals(fields.get(key));}

    /** The ordinary room's two-block-wide opening strips are anchored to
     * one of its four side walls, and move with the complete shaft. The
     * native child may extend above or below the room. */
    private static boolean validMineshaftEntrances(int[] room,Tag raw){
        if(!(raw instanceof ListTag entries)||entries.elements().size()>16)return false;
        for(var item:entries.elements()){
            if(!(item instanceof IntArrayTag ints)||ints.value().length!=6)return false;
            int[] b=ints.value();
            if(b[0]>b[3]||b[1]>b[4]||b[2]>b[5]||b[1]<room[1]-5||b[4]>room[4]+7
                    ||b[0]<room[0]-1||b[3]>room[3]+1||b[2]<room[2]-1||b[5]>room[5]+1)return false;
            boolean eastWest=b[3]-b[0]==1&&(b[0]==room[0]||b[3]==room[3]);
            boolean northSouth=b[5]-b[2]==1&&(b[2]==room[2]||b[5]==room[5]);
            if(!eastWest&&!northSouth)return false;
        }
        return true;
    }

    /** Canonical native single-piece start, with exact stock anchor and
     * native settled height/flags, or the already reconstructed monument
     * building. Old malformed or mixed piece graphs are never repaired in
     * this terminal owner: its physical saved metadata must already match. */
    static java.util.Optional<StructureStarts.Start> exactStockScatteredStart(String name,ChunkPos at,
                                                      CompoundTag saved,SavedTemplateGeometry geometry){
        String kind=geometry.stockScatteredKind(name);
        if(kind==null||!(saved.children().get("references") instanceof IntTag references)||references.value()<0
                ||!(saved.children().get("Children") instanceof ListTag children)||children.elementType()!=10
                ||children.elements().size()!=1||!(children.elements().getFirst() instanceof CompoundTag piece))
            return java.util.Optional.empty();
        var fields=piece.children();
        if(!new StringTag("minecraft:"+kind).equals(fields.get("id"))||!new IntTag(0).equals(fields.get("GD"))
                ||!(fields.get("BB") instanceof IntArrayTag bb)||bb.value().length!=6
                ||!(fields.get("O") instanceof IntTag direction))return java.util.Optional.empty();
        int[] b=bb.value();
        if(b[0]<-30_000_000||b[3]>30_000_000||b[2]<-30_000_000||b[5]>30_000_000
                ||b[1]<-2048||b[4]>2047||b[0]>b[3]||b[1]>b[4]||b[2]>b[5])return java.util.Optional.empty();
        int x=at.x()<<4,z=at.z()<<4,d=direction.value();
        boolean valid=switch(kind){
            // Native buried_treasure mutates the one-cell BB to the actual
            // chest height; the horizontal start anchor is unchanged.
            case "btp" -> d==-1&&b[0]==x+9&&b[3]==x+9&&b[2]==z+9&&b[5]==z+9
                    &&b[1]==b[4]&&b[1]>=-64&&b[1]<=320;
            case "omb" -> d>=0&&d<=3&&b[0]==x-29&&b[1]==39&&b[2]==z-29
                    &&b[3]==x+28&&b[4]==61&&b[5]==z+28;
            case "tedp" -> scatteredShape(fields,b,x,z,d,21,15,21,2,
                    "hasPlacedChest0","hasPlacedChest1","hasPlacedChest2","hasPlacedChest3");
            case "tejp" -> scatteredShape(fields,b,x,z,d,12,10,15,0,
                    "placedMainChest","placedHiddenChest","placedTrap1","placedTrap2");
            case "tesh" -> scatteredShape(fields,b,x,z,d,7,7,9,0,"Witch","Cat");
            default -> false;
        };
        if(!valid||!saved.equals(start(name,at,saved,geometry,OptionalLong.empty())))return java.util.Optional.empty();
        var extra=new LinkedHashMap<>(fields);
        for(var key:List.of("id","BB","O","GD"))extra.remove(key);
        var result=new StructureStarts.Start(name,at.x(),at.z(),references.value(),
                List.of(new StructureStarts.Piece("minecraft:"+kind,box(b),d,0,Map.copyOf(extra))));
        return result.tag().equals(saved)?java.util.Optional.of(result):java.util.Optional.empty();
    }

    private static boolean scatteredShape(Map<String,Tag> fields,int[] b,int x,int z,int direction,
                                          int width,int height,int depth,int sink,String... flags){
        if(direction<0||direction>3||b[0]!=x||b[2]!=z||b[3]-b[0]+1!=((direction&1)==0?width:depth)
                ||b[5]-b[2]+1!=((direction&1)==0?depth:width)||b[4]-b[1]+1!=height
                ||!new IntTag(width).equals(fields.get("Width"))||!new IntTag(height).equals(fields.get("Height"))
                ||!new IntTag(depth).equals(fields.get("Depth"))||!(fields.get("HPos") instanceof IntTag h))return false;
        if(h.value()==-1)return b[1]==64&&java.util.Arrays.stream(flags).allMatch(k->new ByteTag((byte)0).equals(fields.get(k)));
        return h.value()>=0&&h.value()<=320&&b[1]<=h.value()&&b[1]>=h.value()-sink;
    }

    /** The other ordinary immutable terminal stock templates. Native reload
     * reconstructs their boxes from each authenticated template; evaluate
     * exactly that saved shape, never place the piece or trust a stale box. */
    static java.util.Optional<StructureStarts.Start> exactStockTemplateStart(String name,ChunkPos at,CompoundTag saved,
                                                 SavedTemplateGeometry geometry,StockStructureTemplates templates){
        String kind=geometry.stockTemplateStructure(name);
        if(kind==null||!(saved.children().get("references") instanceof IntTag references)||references.value()<0
                ||!(saved.children().get("Children") instanceof ListTag children)||children.elementType()!=10
                ||children.elements().isEmpty()||children.elements().size()>4096
                ||(kind.equals("rupo")||kind.equals("shipwreck"))&&children.elements().size()!=1)
            return java.util.Optional.empty();
        var pieces=new ArrayList<StructureStarts.Piece>();
        for(var value:children.elements()){
            if(!(value instanceof CompoundTag piece))return java.util.Optional.empty();
            var fields=piece.children();
            if(!new StringTag("minecraft:"+kind).equals(fields.get("id"))
                    ||!new IntTag(2).equals(fields.get("O"))
                    ||!(fields.get("GD") instanceof IntTag depth)||depth.value()<0||depth.value()>128
                    ||!(fields.get("BB") instanceof IntArrayTag bb)||bb.value().length!=6
                    ||!geometry.stockTemplatePiece(kind,fields,templates))return java.util.Optional.empty();
            int[] b=bb.value();
            if(b[0]<-30_000_000||b[3]>30_000_000||b[2]<-30_000_000||b[5]>30_000_000
                    ||b[1]<-2048||b[4]>2047||b[0]>b[3]||b[1]>b[4]||b[2]>b[5]
                    ||Math.abs((long)b[0]-(at.x()<<4))>256||Math.abs((long)b[3]-(at.x()<<4))>256
                    ||Math.abs((long)b[2]-(at.z()<<4))>256||Math.abs((long)b[5]-(at.z()<<4))>256)
                return java.util.Optional.empty();
            for(String key:List.of("TPX","TPZ"))if(!(fields.get(key) instanceof IntTag n)
                    ||Math.abs((long)n.value()-(key.equals("TPX")?at.x()<<4:at.z()<<4))>256)return java.util.Optional.empty();
            if(!(fields.get("TPY") instanceof IntTag y)||y.value()<-2048||y.value()>2047)return java.util.Optional.empty();
            var extra=new LinkedHashMap<>(fields);
            for(var key:List.of("id","BB","O","GD"))extra.remove(key);
            pieces.add(new StructureStarts.Piece("minecraft:"+kind,box(b),2,depth.value(),Map.copyOf(extra)));
        }
        if(!saved.equals(start(name,at,saved,geometry,OptionalLong.empty())))return java.util.Optional.empty();
        var result=new StructureStarts.Start(name,at.x(),at.z(),references.value(),List.copyOf(pieces));
        return result.tag().equals(saved)?java.util.Optional.of(result):java.util.Optional.empty();
    }

    private record StockRejectedChildren(CompoundTag remaining){}

    /** Native start_of_tag keeps each successful child and drops one
     * whose known loader throws. Only diagnose failures of the actual
     * ordinary stock hand-built family; the native rejection is certain
     * before any optional template/provider/geometry read. If any sibling
     * is unowned or ambiguous, preserve the whole original start.
     *
     * This canonicalizes a loaded physical row, not a new placement or
     * active-retrogen proof. A wholly rejected list produces no start,
     * as native load_start does. The original document is still owned
     * by the existing physical compare-before-save route. */
    private static StockRejectedChildren definiteHandBuiltRejection(String name,ChunkPos at,CompoundTag saved,
                         SavedTemplateGeometry geometry,OptionalLong seed){
        var header=saved.children();
        if(!header.keySet().equals(Set.of("ChunkX","ChunkZ","references","Children"))
                ||!new IntTag(at.x()).equals(header.get("ChunkX"))||!new IntTag(at.z()).equals(header.get("ChunkZ"))
                ||!(header.get("references") instanceof IntTag refs)||refs.value()<0
                ||!(header.get("Children") instanceof ListTag list)||list.elementType()!=10||list.elements().isEmpty())return null;
        var kept=new ArrayList<Tag>(list.elements().size());
        boolean rejected=false;
        for(var raw:list.elements()){
            if(!(raw instanceof CompoundTag child)||!(child.children().get("id") instanceof StringTag id))return null;
            var fields=child.children();String kind=SavedStructureIndex.pieceKind(id.value());
            if(kind==null||!id.value().equals("minecraft:"+kind)||!geometry.stockHandBuiltReloadPiece(name,kind))return null;
            var normalized=piece(fields,geometry);
            if(normalized!=null){
                if(!child.equals(normalized))return null;
                kept.add(child);continue;
            }
            if(!definiteHandBuiltChildFailure(kind,fields,geometry))return null;
            rejected=true;
        }
        if(!rejected)return null;
        if(kept.isEmpty())return new StockRejectedChildren(null);
        var source=new LinkedHashMap<>(saved.children());source.put("Children",new ListTag(10,kept));
        var rebuilt=start(name,at,new CompoundTag(source),geometry,seed);
        return rebuilt==null?null:new StockRejectedChildren(rebuilt);
    }

    private static boolean definiteHandBuiltChildFailure(String kind,Map<String,Tag> fields,SavedTemplateGeometry geometry){
        var box=fields.get("BB");
        // Native fixed_ints accepts a partial result for >6. Do not
        // misclassify that, inverted boxes, or complex numeric-list rows.
        boolean badBox=box==null||box instanceof IntArrayTag a&&a.value().length<6
                ||box instanceof ByteArrayTag b&&b.value().length<6
                ||box instanceof LongArrayTag c&&c.value().length<6;
        // Exactly the required SmallDoorType.LEGACY_CODEC.
        boolean badDoor=kind.startsWith("sh")&&!Set.of("OPENING","WOOD_DOOR","GRATES","IRON_DOOR")
                .contains(SavedStructureIndex.text(fields,"EntryDoor"));
        if(!badBox&&!badDoor)return false;
        // Check the remaining fields against the exact canonical native
        // hand-built codec after substituting only the already diagnosed
        // failures in a private validation copy. The substitute is never
        // published, placed, or used to infer a piece's geometry.
        var validation=new LinkedHashMap<>(fields);
        if(badBox)validation.put("BB",new IntArrayTag(new int[6]));
        if(badDoor)validation.put("EntryDoor",new StringTag("OPENING"));
        return new CompoundTag(validation).equals(piece(validation,geometry));
    }

    private static CompoundTag start(String name,ChunkPos at,CompoundTag saved,SavedTemplateGeometry geometry,OptionalLong seed) {
        var fields=saved.children();
        if(!(fields.get("Children") instanceof ListTag pieces)||pieces.elements().isEmpty())return null;
        var children=new ArrayList<Tag>(pieces.elements().size());
        for(var raw:pieces.elements()){
            if(!(raw instanceof CompoundTag piece))return null;
            var normalized=piece(piece.children(),geometry);
            // The native reader drops failed pieces; the bounded Java loader
            // preserves an entire start where its input is not supported.
            if(normalized==null)return null;
            children.add(normalized);
        }
        if(name.equals("minecraft:monument")){
            if(!geometry.stockMonument(name))return null;
            var first=((CompoundTag)children.getFirst()).children();
            int[] bb=((IntArrayTag)first.get("BB")).value();
            int orientation=((IntTag)first.get("O")).value();
            if(orientation==-1){
                if(seed.isEmpty())return null;
                var random=WorldgenRandom.legacy(0);
                // Native monument_again sees the original saved start coordinates
                // before reloaded_start writes the containing chunk's coordinates.
                random.setLargeFeatureSeed(seed.getAsLong(),integer(fields,"ChunkX"),integer(fields,"ChunkZ"));
                orientation=(random.nextInt(4)+2)&3;
            }
            children.clear();
            children.add(new StructureStarts.Piece("minecraft:omb",
                    new StructureStarts.Box(bb[0],39,bb[2],bb[0]+57,61,bb[2]+57),orientation,0,Map.of()).tag());
        }
        var result=new HashMap<String,Tag>();
        result.put("ChunkX",new IntTag(at.x()));result.put("ChunkZ",new IntTag(at.z()));
        result.put("references",new IntTag(integer(fields,"references")));
        result.put("Children",new ListTag(10,children));
        return new CompoundTag(result);
    }

    private static CompoundTag piece(Map<String,Tag> source,SavedTemplateGeometry geometry) {
        String kind=SavedStructureIndex.pieceKind(SavedStructureIndex.text(source,"id"));
        if(kind==null||!SavedStructureIndex.knownPiece(kind)
                ||!SavedStructureIndex.fieldsLoad(kind,source)
                ||kind.equals("jigsaw")&&!ordinaryElement(source.get("pool_element")))return null;
        int[] bounds=new BlockEntitySaveOracle.Reader(source).vector("BB",6);
        if(bounds==null)return null;
        boolean template=TEMPLATES.contains(kind);
        boolean jigsaw=kind.equals("jigsaw");
        var box=template||jigsaw?geometry.loadedBox(kind,source):box(bounds);
        if(box==null)return null; // unavailable or older unresolved template
        var out=new HashMap<String,Tag>();
        out.put("id",new StringTag("minecraft:"+kind));
        out.put("BB",new IntArrayTag(new int[]{box.minX(),box.minY(),box.minZ(),box.maxX(),box.maxY(),box.maxZ()}));
        int direction=integer(source,"O");
        out.put("O",new IntTag(template?2:direction==-1?-1:Math.abs(direction%4)));
        putInts(out,source,"GD");
        if(kind.equals("jigsaw")) {
            putInts(out,source,"PosX","PosY","PosZ","ground_level_delta");
            out.put("pool_element",source.get("pool_element")); // native keeps the validated original element
            putText(out,source,"rotation");
            var junctions=new ArrayList<Tag>();
            if(source.get("junctions") instanceof ListTag list)for(var row:list.elements()){
                if(!(row instanceof CompoundTag c))continue;
                var j=new HashMap<String,Tag>();
                for(String name:List.of("source_x","source_ground_y","source_z","delta_y")){
                    var n=BlockEntitySaveOracle.number(c.children().get(name));
                    j.put(name,new IntTag(n==null?0:n.intValue())); // codec gets Number.intValue, not floor
                }
                j.put("dest_proj",new StringTag("rigid".equals(SavedStructureIndex.text(c.children(),"dest_proj"))
                        ?"rigid":"terrain_matching"));
                junctions.add(new CompoundTag(j));
            }
            out.put("junctions",new ListTag(junctions.isEmpty()?0:10,junctions));
            if("ignore_waterlogging".equals(SavedStructureIndex.text(source,"liquid_settings")))
                out.put("liquid_settings",new StringTag("ignore_waterlogging"));
            return new CompoundTag(out);
        }
        if(!template){
            handbuilt(kind,source,out);
            return new CompoundTag(out);
        }
        putInts(out,source,"TPX","TPY","TPZ");
        putText(out,source,"Template");
        switch(kind){
            case "iglu","nefos" -> putText(out,source,"Rot");
            case "ecp" -> {putText(out,source,"Rot");putFlags(out,source,"OW");}
            case "wmp" -> putText(out,source,"Rot","Mi");
            case "shipwreck" -> {
                putFlags(out,source,"isBeached");putText(out,source,"Rot");putFlags(out,source,"height_adjusted");
            }
            case "orp" -> {
                putText(out,source,"Rot");out.put("Integrity",floating(source,"Integrity"));
                putText(out,source,"BiomeType");putFlags(out,source,"IsLarge");
            }
            case "rupo" -> {
                putText(out,source,"Rotation","Mirror","VerticalPlacement");
                var props=((CompoundTag)source.get("Properties")).children();
                var p=new HashMap<String,Tag>();
                for(String flag:List.of("cold","mossiness","air_pocket","overgrown","vines","replace_with_blackstone")){
                    var n=BlockEntitySaveOracle.number(props.get(flag));
                    p.put(flag,flag.equals("mossiness")?floating(props,flag):BlockEntitySaveOracle.flag(n!=null&&n.doubleValue()!=0));
                }
                out.put("Properties",new CompoundTag(p));
            }
            default -> {}
        }
        return new CompoundTag(out);
    }

    private static StructureStarts.Box box(int[] b) {
        return new StructureStarts.Box(Math.min(b[0],b[3]),Math.min(b[1],b[4]),Math.min(b[2],b[5]),
                Math.max(b[0],b[3]),Math.max(b[1],b[4]),Math.max(b[2],b[5]));
    }

    // PieceData.Scattered and own_fields in worldgen/pieces.calx: exact per-type
    // saved fields, enum/number defaults, and no unknown additional data.
    private static void handbuilt(String kind,Map<String,Tag> source,Map<String,Tag> out) {
        if(kind.equals("tedp")||kind.equals("tejp")||kind.equals("tesh")){
            putInts(out,source,"Width","Height","Depth","HPos");
            switch(kind){
                case "tedp" -> putFlags(out,source,"hasPlacedChest0","hasPlacedChest1","hasPlacedChest2","hasPlacedChest3");
                case "tejp" -> putFlags(out,source,"placedMainChest","placedHiddenChest","placedTrap1","placedTrap2");
                case "tesh" -> putFlags(out,source,"Witch","Cat");
                default -> throw new AssertionError(kind);
            }
            return;
        }
        if(kind.startsWith("ms"))out.put("MST",new IntTag(integer(source,"MST")==1?1:0));
        if(kind.startsWith("sh")&&!kind.equals("shipwreck"))putText(out,source,"EntryDoor");
        switch(kind){
            case "mscorridor" -> {putFlags(out,source,"hr","sc","hps");putInts(out,source,"Num");}
            case "mscrossing" -> {
                putFlags(out,source,"tf");out.put("D",new ByteTag((byte)Math.abs(byteValue(source.get("D"))%4)));
            }
            case "msroom" -> {
                var entrances=new ArrayList<Tag>();
                if(source.get("Entrances") instanceof ListTag list)for(int i=0;i<list.elements().size();i++){
                    int[] b=new BlockEntitySaveOracle.Reader(Map.of("BB",ChunkSidecarNbt.item(list,i))).vector("BB",6);
                    if(b!=null)entrances.add(box(b).tag());
                }
                out.put("Entrances",new ListTag(entrances.isEmpty()?0:11,entrances));
            }
            case "nebef" -> putInts(out,source,"Seed");
            case "nesclt","nescrt","shcc" -> putFlags(out,source,"Chest");
            case "nemt","shpr" -> putFlags(out,source,"Mob");
            case "shfc" -> putInts(out,source,"Steps");
            case "sh5c" -> putFlags(out,source,"leftLow","leftHigh","rightLow","rightHigh");
            case "shli" -> putFlags(out,source,"Tall");
            case "shrc" -> putInts(out,source,"Type");
            case "shsd","shstart" -> putFlags(out,source,"Source");
            case "shs" -> putFlags(out,source,"Left","Right");
            default -> {} // plain pieces save only their base fields
        }
    }

    // Nonempty inline processors and custom density constraints need their
    // full codecs. Native jigsaw.processors_key explicitly returns empty for
    // an inline empty list, so this exact no-processor holder is safe.
    static boolean emptyInlineProcessors(Tag data){
        return data instanceof CompoundTag holder&&holder.children().keySet().equals(Set.of("processors"))
                &&holder.children().get("processors") instanceof ListTag list&&list.elements().isEmpty();
    }


    private static boolean ordinaryElement(Tag element) {
        if(!(element instanceof CompoundTag row))return false;
        var fields=row.children();
        String kind=BlockEntitySaveOracle.parseId(SavedStructureIndex.text(fields,"element_type")).id();
        if(kind==null||fields.containsKey("corner_constraint"))return false;
        return switch(kind){
            case "minecraft:empty_pool_element" -> true;
            case "minecraft:single_pool_element","minecraft:legacy_single_pool_element" ->
                    fields.get("processors") instanceof StringTag id&&BlockEntitySaveOracle.parseId(id.value()).id()!=null
                    ||emptyInlineProcessors(fields.get("processors"));
            case "minecraft:feature_pool_element" -> fields.get("feature") instanceof StringTag id
                    &&BlockEntitySaveOracle.parseId(id.value()).id()!=null;
            case "minecraft:list_pool_element" -> fields.get("elements") instanceof ListTag children
                    &&!children.elements().isEmpty()&&children.elements().stream().allMatch(SavedTemplateStarts::ordinaryElement);
            default -> false;
        };
    }

    // NumericTag.getIntOr rounds a floating value down; DFU's codec int does not.
    static int integer(Map<String,Tag> fields,String key) {
        var n=BlockEntitySaveOracle.number(fields.get(key));
        if(n==null)return 0;
        return n instanceof Float||n instanceof Double?(int)Math.floor(n.doubleValue()):n.intValue();
    }
    private static void putInts(Map<String,Tag> out,Map<String,Tag> src,String... keys) {
        for(String key:keys)out.put(key,new IntTag(integer(src,key)));
    }
    private static void putText(Map<String,Tag> out,Map<String,Tag> src,String... keys) {
        for(String key:keys)out.put(key,new StringTag(SavedStructureIndex.text(src,key)));
    }
    private static void putFlags(Map<String,Tag> out,Map<String,Tag> src,String... keys) {
        for(String key:keys){
            out.put(key,BlockEntitySaveOracle.flag(byteValue(src.get(key))!=0));
        }
    }
    private static byte byteValue(Tag tag) {
        var n=BlockEntitySaveOracle.number(tag);
        return n==null?0:n instanceof Float||n instanceof Double
                ?(byte)Math.clamp(Math.floor(n.doubleValue()),-128,127):n.byteValue();
    }
    private static FloatTag floating(Map<String,Tag> source,String key) {
        var n=BlockEntitySaveOracle.number(source.get(key));
        float f=n==null?0:n.floatValue();
        return new FloatTag(f==0f?0f:f);
    }
}
