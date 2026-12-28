package calcite.runtime;

import calcite.wire.NbtCodec.*;
import calcite.wire.PlayTeamPackets;
import calcite.wire.PlayTeamPackets.*;
import java.io.IOException;
import java.util.*;

/** Staged presentation/team membership for the existing exclusive scoreboard owner.
 * Unsupported saved policy data stays read-only; it is never silently normalized. */
final class StockTeamBoard {
    static final List<String> COLORS=List.of("black","dark_blue","dark_green","dark_aqua","dark_red","dark_purple",
            "gold","gray","dark_gray","blue","green","aqua","red","light_purple","yellow","white");
    private static final List<String> VIS=List.of("always","never","hideForOtherTeams","hideForOwnTeam");
    private static final List<String> COLL=List.of("always","never","pushOtherTeams","pushOwnTeam");
    private static final Set<String> FIELDS=Set.of("Name","DisplayName","TeamColor","AllowFriendlyFire","SeeFriendlyInvisibles",
            "MemberNamePrefix","MemberNameSuffix","NameTagVisibility","DeathMessageVisibility","CollisionRule","Players");

    // Native JavaHashSet<String> scans its default .75 table in bucket order,
    // preserving insertion order within each bucket. Removing doesn't shrink it.
    static final class Members {
        private final LinkedHashSet<String> inserted;
        private int capacity;
        private List<String> ordered;
        private ListTag packed;
        Members(){inserted=new LinkedHashSet<>();capacity=16;}
        Members(Members old){
            inserted=new LinkedHashSet<>(old.inserted);capacity=old.capacity;
            ordered=old.ordered;packed=old.packed;
        }
        boolean contains(String name){return inserted.contains(name);}
        private boolean add(String name){
            if(!inserted.add(name))return false;
            ordered=null;packed=null;
            if(inserted.size()>capacity*3L/4)capacity=Math.multiplyExact(capacity,2);
            return true;
        }
        private boolean remove(String name){
            if(!inserted.remove(name))return false;
            ordered=null;packed=null;
            return true;
        }
        List<String> names(){
            // The same native bucket traversal is used for both the saved
            // team and its presentation packet. Cache its immutable view.
            if(ordered==null){
                var list=new ArrayList<>(inserted);
                list.sort(Comparator.comparingInt(n->(n.hashCode()^(n.hashCode()>>>16))&(capacity-1)));
                ordered=List.copyOf(list);
            }
            return ordered;
        }
        ListTag packedNames(){
            // ListTag and all StringTags are immutable. A metadata-only
            // team replacement can keep this exact membership image and
            // its ordering, rather than packing every player again.
            if(packed==null)packed=new ListTag(8,names().stream().map(n->(Tag)new StringTag(n)).toList());
            return packed;
        }
    }

    static final class Team {
        private final String name;
        private final CompoundTag raw;
        private final Members members;
        private final boolean mutable;
        private CompoundTag saved;
        Team(String name,CompoundTag raw,Members members,boolean mutable){
            this.name=name;this.raw=raw;this.members=members;this.mutable=mutable;
        }
        String name(){return name;}
        Members members(){return members;}
        boolean mutable(){return mutable;}

        String color(){return string(raw,"TeamColor",null);}
        Tag display(){return raw.children().getOrDefault("DisplayName",new StringTag(name));}
        Parameters params(){
            var color=Optional.ofNullable(color()).map(n->Color.values()[COLORS.indexOf(n)]);
            int options=(flag(raw,"AllowFriendlyFire")?1:0)|(flag(raw,"SeeFriendlyInvisibles")?2:0);
            return new Parameters(display(),component(raw,"MemberNamePrefix",""),component(raw,"MemberNameSuffix",""),
                    Visibility.values()[VIS.indexOf(string(raw,"NameTagVisibility","always"))],
                    Collision.values()[COLL.indexOf(string(raw,"CollisionRule","always"))],color,options);
        }
        CompoundTag saved(){
            // Canonicalize only recognized static/default teams on a team
            // mutation. Native's codec always emits Name and DisplayName,
            // and omits empty/default fields. Unknown policy rows stay raw.
            if(!mutable)return raw;
            // Published Team rows are immutable. A staged owner copies
            // Members once before its first edit and invalidates this
            // cache on every change. Unrelated teams retain their exact
            // already-packed rows.
            if(saved!=null)return saved;
            var fields=new LinkedHashMap<String,Tag>();
            fields.put("Name",new StringTag(name));fields.put("DisplayName",display());
            if(color()!=null)fields.put("TeamColor",new StringTag(color()));
            for(String field:List.of("MemberNamePrefix","MemberNameSuffix")){
                Tag value=component(raw,field,"");
                if(!new StringTag("").equals(value))fields.put(field,value);
            }
            if(!members.inserted.isEmpty())fields.put("Players",members.packedNames());
            saved=new CompoundTag(fields);
            return saved;
        }
        private Team editMembers(){
            if(!mutable)throw new IllegalStateException("unsupported team membership");
            // Raw contains metadata; canonical saved() derives Players
            // from the staged member owner. Do not sort or pack them
            // between individual changes in the same command.
            return new Team(name,raw,new Members(members),mutable);
        }
        private void addMember(String member){if(members.add(member))saved=null;}
        private void removeMember(String member){if(members.remove(member))saved=null;}
        Team changedText(String field,Tag next){
            var fields=new LinkedHashMap<>(raw.children());
            fields.put(field,next);
            return new Team(name,new CompoundTag(fields),members,mutable);
        }
        Team changedColor(String next){
            var fields=new LinkedHashMap<>(raw.children());
            if(next==null)fields.remove("TeamColor");else fields.put("TeamColor",new StringTag(next));
            return new Team(name,new CompoundTag(fields),members,mutable);
        }
    }
    private final LinkedHashMap<String,Team> teams;
    // Native teamsByPlayer / team_of: member ownership is no longer a scan
    // of every team. A staged copy detaches on its first membership mutation.
    private HashMap<String,String> teamOf;
    private boolean ownsTeamOf=true;
    // One exclusive Members cut per edited team in this command stage.
    // Forking a board revokes both stages' ownership before either edits.
    private final Set<String> ownedMembers=new HashSet<>();
    private ObjectiveSuggestionNames order;
    record UuidMemberChange(String name,StockScoreboardUuidIndex.Change change){}
    // Only UUID membership changes need a scoreboard come/leave receipt.
    // Non-UUID bulk/member metadata paths allocate no per-member receipt.
    private final ArrayList<UuidMemberChange> uuidMemberChanges=new ArrayList<>();
    private void noteUuidMember(String name,boolean joined){
        var id=StockScoreboardUuidIndex.parse(name);
        if(id!=null)uuidMemberChanges.add(new UuidMemberChange(name,new StockScoreboardUuidIndex.Change(id,joined)));
    }
    List<UuidMemberChange> takeUuidMemberChanges(){
        if(uuidMemberChanges.isEmpty())return List.of();
        var out=List.copyOf(uuidMemberChanges);uuidMemberChanges.clear();return out;
    }
    Set<String> memberNames(){return java.util.Collections.unmodifiableSet(teamOf.keySet());}

    private StockTeamBoard(){teams=new LinkedHashMap<>();teamOf=new HashMap<>();order=ObjectiveSuggestionNames.fromTeams(List.of());}
    StockTeamBoard(StockTeamBoard old){
        teams=new LinkedHashMap<>(old.teams);teamOf=old.teamOf;order=old.order;
        // Both versions retain the immutable-by-discipline owner cut until
        // a membership mutation actually occurs. Read-only/visual stages
        // do not copy thousands of unrelated member keys.
        ownsTeamOf=false;old.ownsTeamOf=false;
        old.ownedMembers.clear();
    }
    private void mutateTeamOf(){
        if(!ownsTeamOf){teamOf=new HashMap<>(teamOf);ownsTeamOf=true;}
    }
    static StockTeamBoard load(Tag raw){
        var out=new StockTeamBoard();
        if(raw==null)return out;
        if(!(raw instanceof ListTag list)||!list.elements().isEmpty()&&list.elementType()!=10)throw new IllegalArgumentException("invalid teams");
        var colorErrors=new ArrayList<String>();
        for(Tag row:list.elements()){
            if(!(row instanceof CompoundTag c))throw new IllegalArgumentException("invalid team");
            String name=string(c,"Name",null);
            if(name==null||name.isEmpty()||out.teams.containsKey(name))throw new IllegalArgumentException("invalid team name");
            // PlayerTeam.Packed's optional color enum has a partial default
            // (no color). Recover only this presentation field on a team
            // whose existing stock static/default-policy gate also passes.
            Tag color=c.children().get("TeamColor");
            String colorError=color==null?null:color instanceof StringTag text?
                    (COLORS.contains(text.value())?null:"Unknown element name: "+text.value()):"Not a string";
            Tag display=component(c,"DisplayName",name),prefix=component(c,"MemberNamePrefix",""),suffix=component(c,"MemberNameSuffix","");
            boolean staticVisual=true;
            try{display=StockTeamText.canonical(display);prefix=StockTeamText.canonical(prefix);suffix=StockTeamText.canonical(suffix);}
            catch(IllegalArgumentException unsupported){staticVisual=false;}
            String visibility=string(c,"NameTagVisibility","always"),death=string(c,"DeathMessageVisibility","always"),
                    collision=string(c,"CollisionRule","always");
            if(!VIS.contains(visibility)||!VIS.contains(death)||!COLL.contains(collision))throw new IllegalArgumentException("invalid team policy");
            boolean friendly=flag(c,"AllowFriendlyFire"),invisible=flag(c,"SeeFriendlyInvisibles");
            boolean mutable=staticVisual&&friendly&&invisible&&visibility.equals("always")
                    &&death.equals("always")&&collision.equals("always")&&FIELDS.containsAll(c.children().keySet());
            if(colorError!=null&&!mutable)throw new IllegalArgumentException("invalid team color");
            var set=new Members();Tag names=c.children().get("Players");
            if(names!=null){
                if(!(names instanceof ListTag pl)||!pl.elements().isEmpty()&&pl.elementType()!=8)throw new IllegalArgumentException("invalid team members");
                for(var value:pl.elements()){
                    if(!(value instanceof StringTag n)||out.teamOf.putIfAbsent(n.value(),name)!=null)throw new IllegalArgumentException("duplicate team member");
                    set.add(n.value());
                }
            }
            CompoundTag stored=c;
            if(mutable){
                var fields=new LinkedHashMap<>(c.children());
                fields.put("DisplayName",display);
                fields.put("MemberNamePrefix",prefix);fields.put("MemberNameSuffix",suffix);
                if(colorError!=null){fields.remove("TeamColor");colorErrors.add(colorError);}
                stored=new CompoundTag(fields);
            }
            out.teams.put(name,new Team(name,stored,set,mutable));out.order=out.order.added(name);
        }
        if(!colorErrors.isEmpty())System.getLogger(StockTeamBoard.class.getName()).log(System.Logger.Level.WARNING,
                "Failed to parse saved data for 'SavedDataType[minecraft:scoreboard]': "+String.join("; ",colorErrors.reversed()));
        return out;
    }
    private static String string(CompoundTag raw,String key,String fallback){
        var t=raw.children().get(key);
        if(t==null)return fallback;
        if(t instanceof StringTag v)return v.value();
        throw new IllegalArgumentException("invalid team string");
    }
    private static boolean flag(CompoundTag raw,String key){
        var t=raw.children().get(key);
        if(t==null)return true;
        if(t instanceof ByteTag n&&(n.value()==0||n.value()==1))return n.value()!=0;
        throw new IllegalArgumentException("invalid team flag");
    }
    private static Tag component(CompoundTag raw,String key,String fallback){
        var t=raw.children().getOrDefault(key,new StringTag(fallback));
        if(t instanceof StringTag||t instanceof CompoundTag)return t;
        throw new IllegalArgumentException("unsupported team component");
    }
    Team team(String name){return teams.get(name);}
    List<String> names(){return order.names();}
    Team membership(String member){
        String name=teamOf.get(member);
        return name==null?null:teams.get(name);
    }
    Team create(String name){
        var raw=new CompoundTag(Map.of("Name",new StringTag(name),"DisplayName",new StringTag(name)));
        var t=new Team(name,raw,new Members(),true);
        teams.put(name,t);ownedMembers.add(name);order=order.added(name);return t;
    }
    void remove(String name){
        Team gone=teams.remove(name);
        ownedMembers.remove(name);
        if(gone!=null&&!gone.members.inserted.isEmpty()){
            mutateTeamOf();
            for(String member:gone.members.inserted)if(teamOf.remove(member,name))noteUuidMember(member,false);
        }
        order=order.removed(name);
    }
    void color(String name,String color){
        // Old and new metadata rows share Members. Revoke the editable
        // lease so a later membership change cannot mutate the prior row.
        ownedMembers.remove(name);
        teams.put(name,team(name).changedColor(color));
    }
    void visual(String name,String field,Tag value){
        ownedMembers.remove(name);
        teams.put(name,team(name).changedText(field,value));
    }
    private Team editMembers(String name){
        var current=team(name);
        if(!current.mutable)throw new IllegalStateException("unsupported team membership");
        if(ownedMembers.add(name)){
            current=current.editMembers();
            teams.put(name,current);
        }
        return current;
    }
    void addMember(String name,String member){
        String previous=teamOf.get(member);
        if(previous!=null&&!previous.equals(name))throw new IllegalStateException("member's previous team not removed");
        editMembers(name).addMember(member);
        if(previous==null){mutateTeamOf();teamOf.put(member,name);noteUuidMember(member,true);}
    }
    void removeMember(String name,String member){
        editMembers(name).removeMember(member);
        if(name.equals(teamOf.get(member))){mutateTeamOf();teamOf.remove(member,name);noteUuidMember(member,false);}
    }
    Tag packed(){
        if(teams.isEmpty())return null;
        return new ListTag(10,order.ascending().stream().map(n->(Tag)teams.get(n).saved()).toList());
    }
    List<byte[]> snapshot()throws IOException{
        var packets=new ArrayList<byte[]>();
        for(String name:names()){
            var t=team(name);
            // Do not advertise saved gameplay policies we don't yet enforce.
            if(t.mutable)packets.add(new PlayTeamPackets.Team(name,new Add(t.params(),t.members.names())).encode());
        }
        return packets;
    }
}
