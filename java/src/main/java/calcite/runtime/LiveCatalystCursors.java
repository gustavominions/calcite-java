package calcite.runtime;

import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.world.ChunkPos;
import calcite.world.VanillaWorldRegistries;
import java.io.IOException;
import java.util.*;

/** Actual held catalyst owner: delayed/expired/far, sealed and isolated full-vein/substrate turns. */
final class LiveCatalystCursors {
    private static final int MAX_CHARGE=1000,MAX_CURSORS=32;
    private static final StringTag ID=new StringTag("minecraft:sculk_catalyst");
    private static final String[] FACES={"down","up","north","south","west","east"};
    private static final Set<String> KEYS=Set.of("pos","charge","update_delay","decay_delay","facings");
    private static final VanillaWorldRegistries REGISTRY=VanillaWorldRegistries.v26_4_1();
    private static final int STONE=stock("stone"),SCULK=stock("sculk"),OBSIDIAN=stock("obsidian"),DEEPSLATE=stock("deepslate");
    private static int stock(String name){return REGISTRY.blockStates().decode(new StringTag("minecraft:"+name));}
    // Native non_corner(): x fastest, then y, then z. Corners and center omitted.
    private record Step(int x,int y,int z){
        BlockPos from(BlockPos p){return p.offset(x,y,z);}
        boolean cardinal(){return Math.abs(x)+Math.abs(y)+Math.abs(z)==1;}
    }
    private static final Step[] OFFSETS=offsets();
    private static Step[] offsets(){
        var steps=new ArrayList<Step>(18);
        for(int z=-1;z<=1;z++)for(int y=-1;y<=1;y++)for(int x=-1;x<=1;x++){
            int n=Math.abs(x)+Math.abs(y)+Math.abs(z);
            if(n==1||n==2)steps.add(new Step(x,y,z));
        }
        return steps.toArray(Step[]::new);
    }
    private static boolean sealed(int state){
        // Pinned stock facts: all four are nonreplaceable, nonfluid and
        // full-sturdy on all six faces. Test strictly the exact state IDs.
        return state==STONE||state==SCULK||state==OBSIDIAN||state==DEEPSLATE;
    }
    private static final int AIR=stock("air");
    private static final int[] DRY_VEINS=dryVeins();
    private static final int FULL_VEIN=DRY_VEINS[63];
    private static int[] dryVeins(){
        int[] states=new int[64];states[0]=AIR;
        for(int mask=1;mask<64;mask++){
            var props=new LinkedHashMap<String,Tag>();
            for(int d=0;d<6;d++)props.put(FACES[d],new StringTag(Boolean.toString((mask&(1<<d))!=0)));
            props.put("waterlogged",new StringTag("false"));
            states[mask]=REGISTRY.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:sculk_vein"),
                    "properties",new CompoundTag(props))));
        }
        return states;
    }
    /** The atomic receipt accepts only the ordinary isolated vein transition. */
    static boolean validVeinEdit(int before,int after){
        if(before==AIR)return after==FULL_VEIN;
        if(before!=FULL_VEIN)return false;
        for(int mask=0;mask<63;mask++)if(DRY_VEINS[mask]==after)return true;
        return false;
    }
    /** Actual ordered SAME_POSITION additions for an initially partial dry vein.
     * No cardinal/edge target can be replaced in the admitted obsidian shell. */
    record PartialSpread(int before,List<Integer> writes,int faces){
        PartialSpread{writes=List.copyOf(writes);}
        int last(){return writes.getLast();}
    }
    static PartialSpread partialSpread(int state){
        int initial=0;
        for(int mask=1;mask<63;mask++)if(DRY_VEINS[mask]==state){initial=mask;break;}
        if(initial==0)return null;
        int actual=initial;var writes=new ArrayList<Integer>(5);
        // Native spread_all uses the original state for source/direction
        // eligibility and the evolving state for multiface_valid.
        for(int from=0;from<6;from++)if((initial&(1<<from))!=0)
            for(int d=0;d<6;d++)if((d>>1)!=(from>>1)&&(initial&(1<<d))==0&&(actual&(1<<d))==0){
                actual|=1<<d;writes.add(DRY_VEINS[actual]);
            }
        return writes.isEmpty()?null:new PartialSpread(state,writes,actual);
    }
    static boolean partialEnclosure(LivePlayWorld world,BlockPos center){
        if(!BlockPos.unpack(center.pack()).equals(center)||world.blockEntity(center).isPresent())return false;
        for(var offset:OFFSETS){
            var at=offset.from(center);if(!BlockPos.unpack(at.pack()).equals(at)||world.state(at).orElse(-1)!=OBSIDIAN)return false;
        }
        return true;
    }
    private record Active(boolean sculk,int movement,boolean vein,boolean regrow,int editState,int substrate,PartialSpread partial){
        Active(boolean sculk,int movement,boolean vein,boolean regrow,int editState,int substrate){this(sculk,movement,vein,regrow,editState,substrate,null);}
    }
    private record Terrain(BlockPos pos,int before,int after,BlockPos substrate,PartialSpread partial){
        Terrain(BlockPos pos,int before,int after,BlockPos substrate){this(pos,before,after,substrate,null);}
    }
    private record Pending(Cursor cursor,Active active){}
    private static final Set<String> PARTIAL_OWNER_FIELDS=Set.of("id","x","y","z","keepPacked","cursors");
    private static Cursor partialOwnerCursor(CompoundTag row,BlockPos vein){
        var fields=row.children();if(!PARTIAL_OWNER_FIELDS.containsAll(fields.keySet())||!ID.equals(fields.get("id"))||
                fields.get("keepPacked")!=null&&!new ByteTag((byte)0).equals(fields.get("keepPacked"))||
                !(fields.get("cursors") instanceof ListTag list)||list.elementType()!=10||list.elements().size()!=1)return null;
        var raw=list.elements().getFirst();var c=read(raw);
        return c!=null&&raw.equals(c.save())&&c.pos().equals(vein)&&c.charge()>0&&c.delay()==0?c:null;
    }
    static boolean validPartialOwner(CompoundTag row,BlockPos vein){return partialOwnerCursor(row,vein)!=null;}
    static boolean validPartialResult(CompoundTag row,BlockPos vein,ListTag after,PartialSpread plan){
        var c=partialOwnerCursor(row,vein);if(c==null||!plan.equals(partialSpread(plan.before())))return false;
        int half=c.charge()/2;
        if(after.elements().isEmpty())return after.elementType()==0&&half==0;
        if(after.elementType()!=10||after.elements().size()!=1)return false;
        var raw=after.elements().getFirst();var next=read(raw);
        return next!=null&&raw.equals(next.save())&&next.pos().equals(vein)&&next.charge()>0&&
                (next.charge()==c.charge()||next.charge()==half)&&next.faces()==plan.faces()&&next.delay()==1&&next.decay()==1;
    }
    private final TicketedStockLevel level;
    private final LivePlayWorld world;
    private final LiveBlockUpdates blocks;
    private final LiveFluidWorld fluids;
    LiveCatalystCursors(TicketedStockLevel level,LivePlayWorld world,LiveBlockUpdates blocks,LiveFluidWorld fluids){
        this.level=Objects.requireNonNull(level);this.world=Objects.requireNonNull(world);
        this.blocks=Objects.requireNonNull(blocks);this.fluids=Objects.requireNonNull(fluids);
    }
    private record Cursor(BlockPos pos,int charge,int delay,int decay,int faces) {
        Cursor afterDelay(){return new Cursor(pos,charge,delay-1,decay,faces);}
        Cursor merge(Cursor incoming){return new Cursor(pos,charge+incoming.charge,Math.min(delay,incoming.delay),decay,faces);}
        CompoundTag save(){
            var fields=new LinkedHashMap<String,Tag>();
            fields.put("pos",new IntArrayTag(new int[]{pos.x(),pos.y(),pos.z()}));
            if(charge!=0)fields.put("charge",new IntTag(charge));
            if(decay!=1)fields.put("decay_delay",new IntTag(decay));
            if(delay!=0)fields.put("update_delay",new IntTag(delay));
            if(faces>=0){
                var names=new ArrayList<Tag>();
                for(int i=0;i<6;i++)if((faces&(1<<i))!=0)names.add(new StringTag(FACES[i]));
                fields.put("facings",new ListTag(names.isEmpty()?0:8,names));
            }
            return new CompoundTag(fields);
        }
    }
    private record Event(BlockPos pos,int data,boolean spreadSound){
        Event(BlockPos pos,int data){this(pos,data,false);}
    }
    private static int ranged(Map<String,Tag> fields,String key,int max,int fallback){
        Tag raw=fields.get(key);
        return raw==null?fallback:raw instanceof IntTag n&&n.value()>=0&&n.value()<=max?n.value():-1;
    }
    private static Cursor read(Tag raw){
        // Only the canonical ordinary stock save shape is admitted. Do not
        // canonicalize unknown/malformed guest data as an incidental mutation.
        if(!(raw instanceof CompoundTag row)||!KEYS.containsAll(row.children().keySet())||
                !(row.children().get("pos") instanceof IntArrayTag coordinates))return null;
        int[] xyz=coordinates.value();if(xyz.length!=3)return null;
        var f=row.children();
        int charge=ranged(f,"charge",MAX_CHARGE,0),delay=ranged(f,"update_delay",Integer.MAX_VALUE,0),
                decay=ranged(f,"decay_delay",1,1),faces=-1;
        if(charge<0||delay<0||decay<0)return null;
        if(f.containsKey("facings")){
            if(!(f.get("facings") instanceof ListTag list))return null;
            faces=0;
            for(var name:list.elements()){
                if(!(name instanceof StringTag s))return null;
                int index=0;while(index<FACES.length&&!FACES[index].equals(s.value()))index++;
                if(index==FACES.length)return null;
                faces|=1<<index;
            }
        }
        return new Cursor(new BlockPos(xyz[0],xyz[1],xyz[2]),charge,delay,decay,faces);
    }
    private static boolean far(BlockPos p,BlockPos origin){
        return Math.abs((long)p.x()-origin.x())>1024||Math.abs((long)p.y()-origin.y())>1024||Math.abs((long)p.z()-origin.z())>1024;
    }
    // Read-only preflight. Every possible same-position, cardinal and
    // wrap-around spread target is solid here. No vein placement, discharge
    // write, sensor/shrieker placement, or diagonal movement can occur.
    private Active sealedTurn(BlockPos pos){
        var center=world.state(pos);
        if(center.isEmpty()||!sealed(center.getAsInt()))return null;
        int candidates=0;
        for(int i=0;i<OFFSETS.length;i++){
            var step=OFFSETS[i];var next=step.from(pos);
            if(!BlockPos.unpack(next.pack()).equals(next))return null;
            var state=world.state(next);
            if(state.isEmpty()||!sealed(state.getAsInt()))return null;
            if(step.cardinal()&&state.getAsInt()==SCULK)candidates|=1<<i;
        }
        return new Active(center.getAsInt()==SCULK,candidates,false,false,-1,0);
    }
    private static int face(Step step){
        return step.y()<0?0:step.y()>0?1:step.z()<0?2:step.z()>0?3:step.x()<0?4:5;
    }
    // All possible support/movement cells are held obsidian or sculk,
    // both excluded from the pinned sculk_replaceable tag. Regrow only
    // against obsidian; a six-faced existing vein may discharge any
    // cardinal sculk-facing sides after charge depletion or movement.
    private Active isolatedVein(Cursor c,BlockPos origin){
        var current=world.state(c.pos());
        if(current.isEmpty())return null;
        boolean regrow=current.getAsInt()==AIR&&c.faces()==63&&origin.chunk().equals(c.pos().chunk());
        if(!regrow&&current.getAsInt()!=FULL_VEIN)return null;
        if(world.blockEntity(c.pos()).isPresent())return null;
        int mask=0,movement=0;
        for(int i=0;i<OFFSETS.length;i++){
            var step=OFFSETS[i];var pos=step.from(c.pos());
            if(!BlockPos.unpack(pos.pack()).equals(pos))return null;
            var state=world.state(pos);
            if(state.isEmpty())return null;
            if(state.getAsInt()==OBSIDIAN)continue;
            if(regrow||state.getAsInt()!=SCULK)return null;
            if(step.cardinal()){
                movement|=1<<i;mask|=1<<face(step);
            }
        }
        // With a cardinal sculk neighbour, the cursor either runs out of
        // charge or takes one of those always-unobstructed moves. In both
        // cases on_discharged removes exactly those faces from the old vein.
        int edit=regrow?FULL_VEIN:mask==0?-1:DRY_VEINS[63&~mask];
        if(edit>=0&&!origin.chunk().equals(c.pos().chunk()))return null;
        return new Active(false,movement,true,regrow,edit,0);
    }
    private Active isolatedPartialVein(Cursor c,BlockPos origin){
        if(level.hasRegisteredPlayers()||!world.stablePassiveSupport()||!origin.chunk().equals(c.pos().chunk()))return null;
        var partial=partialSpread(world.state(c.pos()).orElse(-1));
        if(partial==null||!partialEnclosure(world,c.pos()))return null;
        return new Active(false,0,true,false,partial.last(),0,partial);
    }
    // Every possible target and both neighborhoods must be held before
    // selecting one native full-collision stone support. Other candidate
    // stones remain ordinary non-replaceable cells for vein placement.
    // Every noncandidate cell must be inert obsidian.
    private Active isolatedSubstrate(Cursor c,BlockPos origin){
        var center=world.state(c.pos());
        if(center.isEmpty()||center.getAsInt()!=FULL_VEIN||
                !origin.chunk().equals(c.pos().chunk())||world.blockEntity(c.pos()).isPresent())return null;
        int substrates=0;
        for(int i=0;i<OFFSETS.length;i++){
            var step=OFFSETS[i];var at=step.from(c.pos());
            if(!BlockPos.unpack(at.pack()).equals(at))return null;
            var state=world.state(at);
            if(state.isEmpty())return null;
            if(state.getAsInt()==OBSIDIAN)continue;
            if(state.getAsInt()!=STONE||!step.cardinal())return null;
            substrates|=1<<i;
        }
        if(substrates==0)return null;
        for(int choices=substrates;choices!=0;choices&=choices-1){
            var target=OFFSETS[Integer.numberOfTrailingZeros(choices)].from(c.pos());
            if(!origin.chunk().equals(target.chunk())||world.blockEntity(target).isPresent())return null;
            for(var offset:OFFSETS){
                var at=offset.from(target);
                if(at.equals(c.pos()))continue;
                if(!BlockPos.unpack(at.pack()).equals(at))return null;
                var state=world.state(at);
                if(state.isEmpty())return null;
                if(state.getAsInt()==OBSIDIAN)continue;
                if(state.getAsInt()!=STONE||!substrateCandidate(c.pos(),substrates,at))return null;
            }
        }
        return new Active(false,0,true,false,-1,substrates);
    }
    private static boolean substrateCandidate(BlockPos center,int substrates,BlockPos at){
        for(int choices=substrates;choices!=0;choices&=choices-1)
            if(OFFSETS[Integer.numberOfTrailingZeros(choices)].from(center).equals(at))return true;
        return false;
    }
    private static final int[] FACE_STEPS=faceSteps();
    private static int[] faceSteps(){
        var steps=new int[6];
        for(int i=0;i<OFFSETS.length;i++)if(OFFSETS[i].cardinal())steps[face(OFFSETS[i])]=i;
        return steps;
    }
    private int chooseSubstrate(int choices){
        // all_shuffled starts with native Direction ordinal order, not
        // non_corner order. Exactly five draws, then first eligible face.
        int[] faces={0,1,2,3,4,5};
        var random=fluids.random();
        for(int i=6;i>1;i--){
            int j=random.nextInt(i),tmp=faces[i-1];faces[i-1]=faces[j];faces[j]=tmp;
        }
        for(int dir:faces){
            int step=FACE_STEPS[dir];
            if((choices&(1<<step))!=0)return step;
        }
        throw new IllegalStateException("admitted substrate has no native face");
    }
    private static int substrateDischarge(int index){return DRY_VEINS[63&~(1<<face(OFFSETS[index]))];}
    static boolean validSubstrateEdit(BlockPos vein,BlockPos substrate,int oldSubstrate,int oldVein,int newVein){
        if(oldSubstrate!=STONE||oldVein!=FULL_VEIN)return false;
        for(var step:OFFSETS)if(step.cardinal()&&step.from(vein).equals(substrate))
            return newVein==DRY_VEINS[63&~(1<<face(step))];
        return false;
    }
    static int substrateSculk(){return SCULK;}

    private Cursor updateAdmitted(Cursor c,Active active,BlockPos origin){
        int charge=c.charge(),faces=c.faces(),decay=c.decay();
        var pos=c.pos();var random=fluids.random();
        if(active.vein()){
            // The successful substrate branch already consumed the
            // native support shuffle and has no decay draw.
            if(active.substrate()!=0)charge--;
            else{
                for(int i=6;i>1;i--)random.nextInt(i);
                if(random.nextInt(10)==0)charge=(int)((float)charge*.5f);
            }
        }else if(!active.sculk()){
            if(decay==0)charge=0;
        }else if(random.nextInt(10)==0){
            // can_place_growth is false: the above cell was checked solid.
            int dx=pos.x()-origin.x(),dy=pos.y()-origin.y(),dz=pos.z()-origin.z();
            int distance=dx*dx+dy*dy+dz*dz;
            if(random.nextInt(5)==0){
                if(distance<16)charge--;
                else{
                    float outer=(float)Math.sqrt((double)distance)-4f;
                    float factor=Math.min(outer*outer/400f,1f);
                    charge-=Math.max(1,(int)((float)charge*factor*.5f));
                }
            }
        }
        if(charge<=0)return new Cursor(pos,charge,c.delay(),decay,faces);
        // Native movement_pos always shuffles all 18 offsets, even when
        // no destination is available. Substrate access is false for sculk.
        int[] shuffled=new int[OFFSETS.length];
        for(int i=0;i<shuffled.length;i++)shuffled[i]=i;
        for(int i=shuffled.length;i>1;i--){
            int j=random.nextInt(i),tmp=shuffled[i-1];shuffled[i-1]=shuffled[j];shuffled[j]=tmp;
        }
        int move=-1;
        for(int direction:shuffled)if((active.movement()&(1<<direction))!=0)move=direction;
        if(move>=0){pos=OFFSETS[move].from(pos);faces=0;}
        else if(active.sculk())faces=0;
        else if(active.vein())faces=active.partial()==null?63:active.partial().faces();
        return new Cursor(pos,charge,1,(active.sculk()||active.vein())?1:Math.max(0,decay-1),faces);
    }
    boolean tickRow(BlockPos.ChunkPos column,CompoundTag row)throws IOException{
        if(!ID.equals(row.children().get("id")))return false;
        var f=row.children();
        if(!(f.get("x") instanceof IntTag x)||!(f.get("y") instanceof IntTag y)||!(f.get("z") instanceof IntTag z)||
                !(f.get("cursors") instanceof ListTag source)||source.elements().isEmpty()||source.elements().size()>MAX_CURSORS)return true;
        var origin=new BlockPos(x.value(),y.value(),z.value());
        if(!origin.chunk().equals(column)||!level.blocksTicking(new ChunkPos(column.x(),column.z())))return true;
        var state=world.state(origin);
        if(state.isEmpty()||!ID.value().equals(blocks.name(state.getAsInt()))||
                world.blockEntity(origin).filter(row::equals).isEmpty())return true;

        var pending=new ArrayList<Pending>(source.elements().size());
        Terrain terrain=null;
        // Preflight every row before saving, drawing RNG or emitting anything.
        // Other exposed/vein cells remain unsupported, including mixed substrate batches.
        for(var saved:source.elements()){
            var c=read(saved);if(c==null)return true;
            if(far(c.pos(),origin))continue;
            if(!BlockPos.unpack(c.pos().pack()).equals(c.pos()))return true;
            Active active=null;
            if(c.charge()>0&&c.delay()==0){
                active=sealedTurn(c.pos());
                if(active==null)active=isolatedVein(c,origin);
                if(active==null)active=isolatedSubstrate(c,origin);
                if(active==null)active=isolatedPartialVein(c,origin);
                if(active==null)return true;
                if(active.substrate()!=0){
                    if(source.elements().size()!=1)return true;
                    // Every possible random winner needs the full physical
                    // write preflight; an unchosen exposed/foreign target
                    // must not change the level stream.
                    for(int choices=active.substrate();choices!=0;choices&=choices-1){
                        int index=Integer.numberOfTrailingZeros(choices);
                        if(!world.canEditCatalystSubstrate(origin,row,c.pos(),FULL_VEIN,
                                substrateDischarge(index),OFFSETS[index].from(c.pos())))return true;
                    }
                }else if(active.partial()!=null){
                    // A complete single-cursor face journal, not a guessed
                    // terminal state or an exposed/mixed partial-vein turn.
                    if(source.elements().size()!=1||terrain!=null||!world.canEditCatalystPartialVein(origin,row,c.pos(),active.partial()))return true;
                    terrain=new Terrain(c.pos(),active.partial().before(),active.partial().last(),null,active.partial());
                }else if(active.editState()>=0){
                    // A single isolated mutation plan and cursor row share
                    // one physical column commit.
                    if(terrain!=null)return true;
                    terrain=new Terrain(c.pos(),active.regrow()?AIR:FULL_VEIN,active.editState(),null);
                }
            }
            pending.add(new Pending(c,active));
        }
        var processed=new ArrayList<Cursor>(pending.size());
        var representatives=new HashMap<BlockPos,Integer>();
        var charges=new ChargeMap();
        var events=new ArrayList<Event>();
        for(var plan:pending){
            var c=plan.cursor();
            if(c.charge()<=0){events.add(new Event(c.pos(),0));continue;}
            var active=plan.active();
            if(active!=null){
                if(active.regrow()||active.partial()!=null)events.add(new Event(c.pos(),0,true));
                else if(active.substrate()!=0){
                    int winner=chooseSubstrate(active.substrate());
                    var target=OFFSETS[winner].from(c.pos());int mask=1<<winner;
                    active=new Active(false,mask,true,false,substrateDischarge(winner),mask);
                    terrain=new Terrain(c.pos(),FULL_VEIN,active.editState(),target);
                    events.add(new Event(target,0,true));
                }
            }
            var next=active==null?c.afterDelay():updateAdmitted(c,active,origin);
            if(next.charge()<=0){events.add(new Event(next.pos(),0));continue;}
            charges.add(next.pos(),next.charge());
            Integer index=representatives.get(next.pos());
            if(index==null){
                representatives.put(next.pos(),processed.size());processed.add(next);
            }else{
                var kept=processed.get(index);
                if(kept.charge()+next.charge()<=MAX_CHARGE)processed.set(index,kept.merge(next));
                else{
                    if(next.charge()<kept.charge())representatives.put(next.pos(),processed.size());
                    processed.add(next);
                }
            }
        }
        // Fastutil's Object2IntOpenHashMap iteration order, not sorted
        // position or insertion order. Vec3i.hashCode is BlockPos.hashCode.
        for(int i=charges.keys.length-1;i>=0;i--){
            var pos=charges.keys[i];if(pos==null)continue;
            var kept=processed.get(representatives.get(pos));
            if(kept.faces()<0)continue;
            int souls=(int)(Math.log1p(charges.values[i])/(double)2.3f)+1;
            events.add(new Event(pos,(souls<<6)+kept.faces()));
        }
        var tags=processed.stream().map(c->(Tag)c.save()).toList();
        var after=new ListTag(tags.isEmpty()?0:10,tags);
        // The Java owner publishes effects only after successful physical
        // persistence; preserve native event order within the saved turn.
        if(!after.equals(source)&&(terrain==null?world.blockEntityField(origin,"cursors",after):
                terrain.partial()!=null?world.editCatalystPartialVein(origin,row,after,terrain.pos(),terrain.partial()):
                terrain.substrate()==null?world.editCatalystVein(origin,row,after,terrain.pos(),terrain.before(),terrain.after()):
                world.editCatalystSubstrate(origin,row,after,terrain.pos(),terrain.before(),terrain.after(),terrain.substrate())))
            for(var event:events){
                if(event.spreadSound())fluids.stockSound(event.pos(),"minecraft:block.sculk.spread",1f,1f);
                else fluids.eventFrom(event.pos(),3006,event.data(),-1);
            }
        return true;
    }
    void tick(Set<BlockPos.ChunkPos> columns)throws IOException{
        for(var column:columns){
            var at=new ChunkPos(column.x(),column.z());if(!level.blocksTicking(at))continue;
            var full=level.full(at).orElse(null);
            if(full==null||full.document()==null||!(full.document().tag().children().get("block_entities") instanceof ListTag rows))continue;
            for(var raw:rows.elements())if(raw instanceof CompoundTag row)tickRow(column,row);
        }
    }
    private static final class ChargeMap {
        private BlockPos[] keys=new BlockPos[32];
        private int[] values=new int[32];
        private int size;
        private static int mixed(BlockPos pos){int h=pos.hashCode()*-1640531527;return h^(h>>>16);}
        void add(BlockPos pos,int charge){
            int slot=mixed(pos)&(keys.length-1);
            while(keys[slot]!=null){
                if(keys[slot].equals(pos)){values[slot]+=charge;return;}
                slot=(slot+1)&(keys.length-1);
            }
            keys[slot]=pos;values[slot]=charge;
            if(size++>=keys.length*3/4)rehash();
        }
        private void rehash(){
            var old=keys;var previous=values;keys=new BlockPos[old.length*2];values=new int[keys.length];
            for(int i=old.length-1;i>=0;i--){
                var pos=old[i];if(pos==null)continue;
                int slot=mixed(pos)&(keys.length-1);
                while(keys[slot]!=null)slot=(slot+1)&(keys.length-1);
                keys[slot]=pos;values[slot]=previous[i];
            }
        }
    }
}
