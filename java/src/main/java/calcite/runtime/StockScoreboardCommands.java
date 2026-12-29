package calcite.runtime;

import calcite.command.StockPlayerSelectors;
import calcite.world.CommandSnbtPrefix;
import calcite.world.SavedWorldStart;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayScoreboardPackets.*;
import calcite.wire.TranslatableText;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.HashSet;

import static calcite.runtime.StockCommandFeedback.*;

/** Persistent server scoreboard and its stock command mutations. Owned by the tick thread. */
public final class StockScoreboardCommands {
    private static final List<String> CUSTOM_ORDER=List.of("dummy","trigger","deathCount","playerKillCount","totalKillCount",
            "health","food","air","armor","xp","level");
    private static final Set<String> CUSTOM=Set.copyOf(CUSTOM_ORDER);
    private static final Set<String> READ_ONLY=Set.of("health","food","air","armor","xp","level");
    private static final List<String> COLORS=List.of("black","dark_blue","dark_green","dark_aqua","dark_red","dark_purple",
            "gold","gray","dark_gray","blue","green","aqua","red","light_purple","yellow","white");
    private static final int[] LOCATOR_COLORS={0x303030,0x0000aa,0x00aa00,0x00aaaa,0xaa0000,0xaa00aa,
            0xffaa00,0xaaaaaa,0x555555,0x5555ff,0x55ff55,0x55ffff,0xff5555,0xff55ff,0xffff55,0xffffff};
    private volatile Map<String,Integer> locatorColors;
    private StockTeamBoard teams;
    @FunctionalInterface private interface Writer { void write(CompoundTag before,CompoundTag next)throws IOException; }
    private final Writer writer;
    private CompoundTag durable,committed;
    private final Map<String,CompoundTag> objectives=new LinkedHashMap<>();
    // Native for_all traverses the added objectives in owner order. Keep
    // that exact order for the physically represented passive criteria.
    private final Map<String,LinkedHashSet<String>> passiveObjectives=new HashMap<>();
    private final Map<String,LinkedHashSet<String>> eventObjectives=new HashMap<>();
    // The original supplies trigger names in OpenHashMap scan order. Keep
    // that independent ordering witness without changing stored objective data.
    private ObjectiveSuggestionNames suggestionNames,committedSuggestionNames;
    // Native holder membership persists in memory even when objective removal
    // leaves the holder without any score; it is not an extra saved-data field.
    private ObjectiveSuggestionNames holderNames,committedHolderNames;
    private final StockScoreboardUuidIndex uuidHolders=new StockScoreboardUuidIndex();
    private final ArrayList<StockScoreboardUuidIndex.Change> pendingUuidHolders=new ArrayList<>();
    private void queueUuidHolder(String name,boolean entered,StockTeamBoard board){
        if(board!=null&&board.membership(name)!=null)return;
        var id=StockScoreboardUuidIndex.parse(name);
        if(id!=null)pendingUuidHolders.add(new StockScoreboardUuidIndex.Change(id,entered));
    }
    private void commitUuidHolders(){
        for(var change:pendingUuidHolders)uuidHolders.apply(change);
        pendingUuidHolders.clear();
    }
    synchronized long stockUuidStamp(){return uuidHolders.stamp();}
    synchronized int stockUuidNames(UUID id){return uuidHolders.count(id);}

    private record ScoreKey(String holder,String objective) {}
    private final Map<ScoreKey,CompoundTag> scores=new LinkedHashMap<>();
    // Native playerScores groups each holder's rows by objective. Keep the
    // existing observable flat table order for saved bytes and packets, and
    // an owner-local holder index for listing/resetting individual rows.
    private final Map<String,LinkedHashSet<ScoreKey>> scoresByHolder=new HashMap<>();
    private final Map<DisplaySlot,String> slots=new LinkedHashMap<>();
    private final Map<String,Tag> other=new LinkedHashMap<>();

    /** Detached fixture projection; production opens the exclusive SavedWorldStart instead. */
    public static StockScoreboardCommands open(Path world)throws IOException {
        var file=StockCommandFiles.directory(world).resolve("scoreboard.dat");
        var root=StockCommandFiles.read(file);
        var data=root.children().get("data") instanceof CompoundTag tag?tag:new CompoundTag(Map.of());
        return new StockScoreboardCommands(data,(before,next)->StockCommandFiles.write(file,StockCommandFiles.root(next)));
    }
    public static StockScoreboardCommands open(SavedWorldStart world)throws IOException{
        var save=world.stockScoreboard();
        return new StockScoreboardCommands(save.data(),save::checkpoint);
    }
    private StockScoreboardCommands(CompoundTag data,Writer writer){
        this.writer=writer;
        restore(data);
        suggestionNames=ObjectiveSuggestionNames.from(objectives.keySet());
        committedSuggestionNames=suggestionNames;
        holderNames=ObjectiveSuggestionNames.from(scores.keySet().stream().map(ScoreKey::holder).toList());
        committedHolderNames=holderNames;
        durable=data;committed=packed();
        // Do not normalize malformed/unfamiliar team records over their file.
        // The existing display-name/color readers remain independent of this owner.
        try{teams=StockTeamBoard.load(other.get("Teams"));}
        catch(IllegalArgumentException unsupported){teams=null;}
        locatorColors=locatorColors(other.get("Teams"));
        for(String holder:holderNames.names())queueUuidHolder(holder,true,null);
        if(teams!=null)for(String member:teams.memberNames())if(!holderNames.contains(member))queueUuidHolder(member,true,null);
        commitUuidHolders();
    }
    private void restore(CompoundTag data){
        objectives.clear();passiveObjectives.clear();eventObjectives.clear();scores.clear();scoresByHolder.clear();slots.clear();other.clear();
        other.putAll(data.children());
        for(Tag tag:list(data.children().get("Objectives")))if(tag instanceof CompoundTag obj) {
            String name=str(obj,"Name","");if(!name.isEmpty())objectives.put(name,obj);
        }
        objectives.forEach(this::indexPassiveObjective);
        int badScores=0;
        for(Tag tag:list(data.children().get("PlayerScores")))if(tag instanceof CompoundTag score) {
            var key=new ScoreKey(str(score,"Name",""),str(score,"Objective",""));
            if(objectives.containsKey(key.objective)){
                if(score.children().containsKey("Score")&&!numeric(score.children().get("Score")))badScores++;
                storeIndexedScore(key,score);
            }
        }
        if(badScores!=0)System.getLogger(StockScoreboardCommands.class.getName()).log(System.Logger.Level.WARNING,
                "Failed to parse saved data for 'SavedDataType[minecraft:scoreboard]': "+
                String.join("; ",java.util.Collections.nCopies(badScores,"Not a number")));
        if(data.children().get("DisplaySlots") instanceof CompoundTag displays)
            for(var e:displays.children().entrySet()) {
                var slot=slot(e.getKey());
                if(slot!=null&&e.getValue() instanceof StringTag value&&objectives.containsKey(value.value()))
                    slots.put(slot,value.value());
            }
    }

    private static boolean stockEventCriterion(String criterion){
        if(criterion.equals("deathCount")||criterion.equals("totalKillCount")||criterion.equals("playerKillCount"))return true;
        if(criterion.startsWith("teamkill."))return COLORS.contains(criterion.substring("teamkill.".length()));
        return criterion.startsWith("killedByTeam.")&&COLORS.contains(criterion.substring("killedByTeam.".length()));
    }

    private void indexPassiveObjective(String name,CompoundTag objective){
        String criterion=str(objective,"CriteriaName","dummy");
        if(stockEventCriterion(criterion))eventObjectives.computeIfAbsent(criterion,ignored->new LinkedHashSet<>()).add(name);
        else if(StockPassiveScoreCriteria.supported(criterion))
            passiveObjectives.computeIfAbsent(criterion,ignored->new LinkedHashSet<>()).add(name);
    }
    private void removePassiveObjective(String name,CompoundTag objective){
        String criterion=str(objective,"CriteriaName","dummy");
        if(stockEventCriterion(criterion)){
            var names=eventObjectives.get(criterion);
            if(names!=null&&names.remove(name)&&names.isEmpty())eventObjectives.remove(criterion);
            return;
        }
        var names=passiveObjectives.get(criterion);
        if(names==null)return;
        names.remove(name);
        if(names.isEmpty())passiveObjectives.remove(criterion);
    }
    private static Map<String,Integer> locatorColors(Tag teams){
        var result=new LinkedHashMap<String,Integer>();
        for(var tag:list(teams))if(tag instanceof CompoundTag team){
            int color=COLORS.indexOf(str(team,"TeamColor",""));
            for(var member:list(team.children().get("Players")))if(member instanceof StringTag player){
                if(color<0)result.remove(player.value());
                else result.put(player.value(),LOCATOR_COLORS[color]);
            }
        }
        return Map.copyOf(result);
    }

    /** Native team fallback uses dark gray for black; -1 means no configured team color. */
    public int locatorTeamColor(String profile){return locatorColors.getOrDefault(profile,-1);}

    private static List<Tag> list(Tag tag){return tag instanceof ListTag l?l.elements():List.of();}
    private static String str(CompoundTag tag,String name,String fallback){
        return tag.children().get(name) instanceof StringTag s?s.value():fallback;
    }
    private static boolean numeric(Tag value){
        return switch(value){
            case ByteTag t -> true;case ShortTag t -> true;case IntTag t -> true;case LongTag t -> true;
            case FloatTag t -> true;case DoubleTag t -> true;case null,default -> false;
        };
    }
    /** Native Score.Packed Codec.INT uses Number.intValue, not NBT getIntOr
     * (floating values truncate rather than floor). Missing/invalid is zero. */
    private static int value(CompoundTag tag){
        if(tag==null)return 0;
        return switch(tag.children().get("Score")){
            case ByteTag n -> n.value();case ShortTag n -> n.value();case IntTag n -> n.value();
            case LongTag n -> (int)n.value();case FloatTag n -> (int)n.value();case DoubleTag n -> (int)n.value();
            case null,default -> 0;
        };
    }
    // Detached state only; durable still names the original captured file.
    // Preserve other score fields, including opaque content and lock state.
    private static CompoundTag canonicalScore(CompoundTag tag){
        Tag raw=tag.children().get("Score");
        if(raw==null||raw instanceof IntTag already&&already.value()!=0)return tag;
        int value=value(tag);
        return with(tag,"Score",value==0?null:new IntTag(value));
    }
    synchronized java.util.function.Predicate<UUID> residentSelectorFilter(StockResidentScoreFilter filter){
        if(filter.team()!=null&&teams==null)throw new IllegalArgumentException("unowned scoreboard team");
        return uuid->selectorScoreMatches(uuid.toString(),filter);
    }
    synchronized java.util.function.Predicate<PreparedCohortService.Player> playerSelectorFilter(StockResidentScoreFilter filter){
        if(filter.team()!=null&&teams==null)throw new IllegalArgumentException("unowned scoreboard team");
        return player->selectorScoreMatches(player.name(),filter);
    }
    synchronized Tag residentActorDisplay(StockResidentActor actor){
        if(teams==null)throw new IllegalArgumentException("unowned resident team");
        var bare=actor.bareDisplay();
        var team=teams.membership(actor.pick().uuid().toString());if(team==null)return bare;
        if(!team.mutable())throw new IllegalArgumentException("unowned resident team presentation");
        var params=team.params();var inner=new LinkedHashMap<String,Tag>(bare.children());
        Tag hover=inner.remove("hover_event"),insertion=inner.remove("insertion");
        var outer=new LinkedHashMap<String,Tag>();outer.put("text",new StringTag(""));
        outer.put("extra",new ListTag(10,List.of(componentCompound(params.prefix()),new CompoundTag(inner),componentCompound(params.suffix()))));
        params.color().ifPresent(c->outer.put("color",new StringTag(c.name().toLowerCase(java.util.Locale.ROOT))));
        outer.put("hover_event",hover);outer.put("insertion",insertion);
        return new CompoundTag(outer);
    }
    private static CompoundTag componentCompound(Tag tag){
        if(tag instanceof CompoundTag c)return c;
        if(tag instanceof StringTag text)return new CompoundTag(Map.of("text",text));
        throw new IllegalArgumentException("unowned component");
    }
    private static TranslatableText.Text residentScoreFeedback(StockResidentActor actor,Tag display){
        var out=new LinkedHashMap<String,Tag>(componentCompound(display).children());
        out.put("hover_event",new CompoundTag(Map.of("action",new StringTag("show_text"),"value",new StringTag(actor.pick().uuid().toString()))));
        return new TranslatableText.Text(new CompoundTag(out));
    }
    synchronized boolean residentStaticObjective(String objective){
        var row=objectives.get(objective);
        return row!=null&&str(row,"CriteriaName","dummy").equals("dummy")&&!autoUpdate(row);
    }
    synchronized ScoreGetOutcome residentGet(StockResidentActor actor,Tag display,String objective,boolean feedback)throws IOException{
        return getScore(actor.pick().uuid().toString(),objective,feedback,residentScoreFeedback(actor,display));
    }
    synchronized ScoreGetOutcome residentMatches(StockResidentActor actor,String objective,StockResidentScoreFilter.Range range,boolean expected,boolean feedback)throws IOException{
        if(!objectives.containsKey(objective))return new ScoreGetOutcome(false,0,reply(true,true,"arguments.objective.notFound",text(objective)).orElseThrow());
        var score=scores.get(new ScoreKey(actor.pick().uuid().toString(),objective));
        boolean pass=(score!=null&&range.matches(value(score)))==expected;
        return new ScoreGetOutcome(pass,pass?1:0,reply(feedback,!pass,pass?"commands.execute.conditional.pass":"commands.execute.conditional.fail").orElseThrow());
    }
    synchronized ScoreGetOutcome residentAdd(StockResidentActor actor,Tag display,String objective,int amount,boolean feedback,
            PreparedCohortService.CommandAccess access)throws IOException{
        if(!residentStaticObjective(objective)||amount<0)throw new IllegalArgumentException("unowned resident score objective");
        var key=new ScoreKey(actor.pick().uuid().toString(),objective);
        int after=value(scores.get(key))+amount;
        residentSetScore(key,after,access);
        return new ScoreGetOutcome(true,after,reply(feedback,false,"commands.scoreboard.players.add.success.single",number(amount),
                listingObjective(objective,objectives.get(objective)),residentScoreFeedback(actor,display),number(after)).orElseThrow());
    }
    synchronized ScoreGetOutcome residentFakeAdd(String holder,String objective,int amount,int permission,boolean feedback,
            PreparedCohortService.Player source,List<PreparedCohortService.Player> players,PreparedCohortService.CommandAccess access)throws IOException{
        if(!residentStaticObjective(objective)||amount<0||!holder.matches("#[A-Za-z0-9_.+-]+"))throw new IllegalArgumentException("unowned fake score objective");
        var result=execute("scoreboard players add "+holder+" "+objective+" "+amount,permission,feedback,source,players,access);
        if(result.isEmpty())throw new IOException("preflighted resident score add unavailable");
        return new ScoreGetOutcome(true,value(scores.get(new ScoreKey(holder,objective))),result.orElseThrow());
    }
    synchronized void residentStore(StockResidentActor actor,String objective,boolean success,int result,boolean storeSuccess,
            PreparedCohortService.CommandAccess access)throws IOException{
        if(!residentStaticObjective(objective))throw new IllegalArgumentException("unowned resident store objective");
        residentSetScore(new ScoreKey(actor.pick().uuid().toString(),objective),storeSuccess?(success?1:0):(success?result:0),access);
    }
    private void residentSetScore(ScoreKey key,int after,PreparedCohortService.CommandAccess access)throws IOException{
        var original=scores.get(key);boolean fresh=original==null;
        if(fresh)original=newScore(key.holder,key.objective);
        var edits=new LinkedHashMap<ScoreKey,CompoundTag>();var packets=new ArrayList<byte[]>();
        stageOperationScore(edits,key,original,after,null,fresh,tracked().contains(key.objective),packets);
        if(!edits.isEmpty()){edits.forEach(this::putScore);save();}
        if(!packets.isEmpty())access.broadcast(List.copyOf(packets));
    }
    private synchronized boolean selectorScoreMatches(String holder,StockResidentScoreFilter filter){
        if(filter.team()!=null){
            var member=teams.membership(holder);String name=member==null?"":member.name();
            if(name.equals(filter.team())==filter.inverted())return false;
        }
        for(var row:filter.scores().entrySet()){
            var score=scores.get(new ScoreKey(holder,row.getKey()));
            if(score==null||!objectives.containsKey(row.getKey())||!row.getValue().matches(value(score)))return false;
        }
        return true;
    }
    /** Detached scoreboard data for owner-thread chat presentation. */
    public synchronized CompoundTag chatData(){return new CompoundTag(new LinkedHashMap<>(other));}
    private static CompoundTag with(CompoundTag tag,String key,Tag value) {
        var fields=new LinkedHashMap<>(tag.children());
        if(value==null)fields.remove(key);else fields.put(key,value);
        return new CompoundTag(fields);
    }
    private static String slotName(DisplaySlot slot) {
        int index=slot.ordinal();
        return index==0?"list":index==1?"sidebar":index==2?"below_name":"sidebar.team."+COLORS.get(index-3);
    }
    private static DisplaySlot slot(String name) {
        for(var slot:DisplaySlot.values())if(slotName(slot).equals(name))return slot;
        return null;
    }
    private static Tag title(CompoundTag obj,String fallback) {
        Tag title=obj.children().get("DisplayName");
        return title instanceof StringTag||title instanceof CompoundTag||title instanceof ListTag?title:new StringTag(fallback);
    }
    private static Optional<NumberFormat> formatOnWire(Tag tag) {
        if(!(tag instanceof CompoundTag format))return Optional.empty();
        String type=str(format,"type","");
        if(type.equals("blank")||type.equals("minecraft:blank"))return Optional.of(Blank.INSTANCE);
        if(type.equals("styled")||type.equals("minecraft:styled")) {
            var fields=new LinkedHashMap<>(format.children());
            fields.remove("type");
            return Optional.of(new Styled(new CompoundTag(fields)));
        }
        if(type.equals("fixed")||type.equals("minecraft:fixed")) {
            Tag value=format.children().get("value");
            if(value instanceof StringTag||value instanceof CompoundTag||value instanceof ListTag)
                return Optional.of(new Fixed(value));
        }
        return Optional.empty();
    }
    private static CompoundTag newObjective(String name,String criteria,Tag shown){
        // Native objective_tag omits the dummy criterion and integer
        // render defaults. add_objective selects hearts for health.
        var fields=new HashMap<String,Tag>();
        fields.put("Name",new StringTag(name));
        if(!criteria.equals("dummy"))fields.put("CriteriaName",new StringTag(criteria));
        fields.put("DisplayName",shown);
        if(criteria.equals("health"))fields.put("RenderType",new StringTag("hearts"));
        return new CompoundTag(fields);
    }
    private static ObjectiveView view(String name,CompoundTag obj) {
        return new ObjectiveView(title(obj,name),str(obj,"RenderType","").equals("hearts")?Render.HEARTS:Render.INTEGER,
                formatOnWire(obj.children().get("format")));
    }
    private Set<String> tracked(){return new LinkedHashSet<>(slots.values());}
    private static final DisplaySlot[] TRACKING_SLOTS=DisplaySlot.values();
    // Native set_display/getStartTrackingPackets/getStopTrackingPackets:
    // compute the precise slot/objective transition on its staged copy,
    // preserving the duplicate Display packet where the old objective
    // remains tracked and the new objective already was tracked.
    private void changeDisplay(Map<DisplaySlot,String> staged,DisplaySlot slot,String name,
                               List<byte[]> packets)throws IOException{
        String old=staged.get(slot);
        boolean wasTracked=name!=null&&staged.containsValue(name);
        if(name==null)staged.remove(slot);else staged.put(slot,name);
        if(old!=null&&!old.equals(name)){
            if(staged.containsValue(old))packets.add(new SetDisplayObjective(slot,Optional.ofNullable(name)).encode());
            else packets.add(new SetObjective(old,Remove.INSTANCE).encode());
        }
        if(name==null)return;
        if(wasTracked){
            packets.add(new SetDisplayObjective(slot,Optional.of(name)).encode());
            return;
        }
        packets.add(new SetObjective(name,new Add(view(name,objectives.get(name)))).encode());
        for(var s:TRACKING_SLOTS)if(name.equals(staged.get(s)))
            packets.add(new SetDisplayObjective(s,Optional.of(name)).encode());
        // Native scores_of scans the holder OpenHashMap in iterator
        // order, opposite its ascending getTrackedPlayers() stream.
        for(String holder:holderNames.names()){
            var score=scores.get(new ScoreKey(holder,name));
            if(score!=null)packets.add(new SetScore(holder,name,value(score),Optional.ofNullable(score.children().get("display")),
                    formatOnWire(score.children().get("format"))).encode());
        }
    }
    private void installDisplay(Map<DisplaySlot,String> staged){
        slots.clear();slots.putAll(staged);
    }
    public synchronized List<byte[]> snapshot()throws IOException {
        var packets=new ArrayList<byte[]>();
        var tracked=tracked();
        for(String name:tracked)if(objectives.containsKey(name))
            packets.add(new SetObjective(name,new Add(view(name,objectives.get(name)))).encode());
        for(var e:slots.entrySet())packets.add(new SetDisplayObjective(e.getKey(),Optional.of(e.getValue())).encode());
        for(var e:scores.entrySet())if(tracked.contains(e.getKey().objective))
            packets.add(new SetScore(e.getKey().holder,e.getKey().objective,value(e.getValue()),
                    Optional.ofNullable(e.getValue().children().get("display")),formatOnWire(e.getValue().children().get("format"))).encode());
        return List.copyOf(packets);
    }
    /** Join-time snapshot only: teams arrive before tracked objective data.
     * Scoreboard mutations must not resend a team's Add packet. */
    public synchronized List<byte[]> joinSnapshot()throws IOException{
        var packets=new ArrayList<byte[]>();
        if(teams!=null)packets.addAll(teams.snapshot());
        packets.addAll(snapshot());return List.copyOf(packets);
    }
    private CompoundTag packed(){
        var fields=new LinkedHashMap<>(other);
        fields.put("Objectives",new ListTag(objectives.isEmpty()?0:10,new ArrayList<>(objectives.values())));
        fields.put("PlayerScores",new ListTag(scores.isEmpty()?0:10,new ArrayList<>(scores.values())));
        var displays=new LinkedHashMap<String,Tag>();
        slots.forEach((slot,name)->displays.put(slotName(slot),new StringTag(name)));
        fields.put("DisplaySlots",new CompoundTag(displays));
        return new CompoundTag(fields);
    }
    private void save()throws IOException {
        var next=packed();
        if(next.equals(committed)){
            // A reset can remove a holder whose last objective was already
            // removed. No physical bytes change, but membership is committed.
            committedHolderNames=holderNames;
            commitUuidHolders();
            return;
        }
        try{
            writer.write(durable,next);
        }catch(IOException|RuntimeException failure){
            // Never publish a speculative mutation after a refused save. A possibly
            // partial physical write also fences further saves of the entire world.
            restore(committed);
            suggestionNames=committedSuggestionNames;
            holderNames=committedHolderNames;
            pendingUuidHolders.clear();
            throw failure;
        }
        durable=next;committed=next;
        committedSuggestionNames=suggestionNames;
        committedHolderNames=holderNames;
        commitUuidHolders();
    }
    private void publish(Set<String> previous,PreparedCohortService.CommandAccess access)throws IOException {
        save();
        var packets=new ArrayList<byte[]>();
        for(String name:previous)packets.add(new SetObjective(name,Remove.INSTANCE).encode());
        packets.addAll(snapshot());
        if(!packets.isEmpty())access.broadcast(List.copyOf(packets));
    }
    private static Tag component(String input) {
        var parsed=CommandSnbtPrefix.read(input,0);
        if(parsed.isEmpty()||parsed.orElseThrow().translation()!=null||parsed.orElseThrow().end()!=input.length())
            throw new IllegalArgumentException("invalid component");
        Tag raw=parsed.orElseThrow().value();
        // Keep the prior component route for other preexisting scoreboard
        // commands; static literal text uses the native canonical codec.
        try{return StockTeamText.canonical(raw);}
        catch(IllegalArgumentException unsupported){return raw;}
    }
    private static boolean criterion(String s) {
        if(CUSTOM.contains(s))return true;
        for(String color:COLORS)if(s.equals("teamkill."+color)||s.equals("killedByTeam."+color))return true;
        try{return StatisticRegistry.VANILLA_26_4_1.criterion(s).isPresent();}
        catch(IllegalArgumentException bad){return false;}
    }
    private List<String> holders(String arg,PreparedCohortService.Player source,
            List<PreparedCohortService.Player> players) {
        if(arg.equals("*"))return holderNames.ascending();
        if(arg.startsWith("@"))return StockPlayerSelectors.select(arg,source,players).stream().map(PreparedCohortService.Player::name).toList();
        return List.of(namedHolder(arg,players));
    }
    /** Native player_called resolves a literal online profile name without
     * regard to case; fake names beginning with # remain literal. */
    private static String namedHolder(String arg,List<PreparedCohortService.Player> players){
        if(arg.startsWith("#"))return arg;
        String lower=arg.toLowerCase(java.util.Locale.ROOT);
        PreparedCohortService.Player first=null;
        boolean ordered=players.stream().allMatch(p->p.selectorJoined()>0);
        for(var player:players)if(player.name().toLowerCase(java.util.Locale.ROOT).equals(lower)){
            if(first==null||ordered&&player.selectorJoined()<first.selectorJoined())first=player;
        }
        return first==null?arg:first.name();
    }
    private static List<PreparedCohortService.Player> joined(List<PreparedCohortService.Player> players){
        if(players.size()<2||players.stream().anyMatch(p->p.selectorJoined()<=0))return players;
        var sorted=new ArrayList<>(players);sorted.sort(java.util.Comparator.comparingLong(PreparedCohortService.Player::selectorJoined));
        return sorted;
    }
    private List<String> enableSuggestions(String target,PreparedCohortService.Player source,
                                           java.util.function.Supplier<List<PreparedCohortService.Player>> roster){
        if(source==null)return null;
        // Only proven ordinary literal/fake/wildcard and nonrandom player
        // selectors. UUIDs and other entity/selector scopes stay unclaimed.
        if(!target.equals("*")&&!target.equals("@a")&&!target.equals("@s")&&!target.matches("[#A-Za-z0-9_.+-]+"))return null;
        try{java.util.UUID.fromString(target);return null;}
        catch(IllegalArgumentException notUuid){}
        var players=target.equals("*")||target.startsWith("#")||target.equals("@s")?List.of(source):roster.get();
        var selected=holders(target,source,players);
        var out=new ArrayList<String>();
        for(String name:suggestionNames.names()){
            if(!str(objectives.get(name),"CriteriaName","dummy").equals("trigger"))continue;
            for(String holder:selected){
                var score=scores.get(new ScoreKey(holder,name));
                if(score==null||locked(score)){out.add(name);break;}
            }
        }
        return out;
    }
    // The immutable criteria vocabulary is only materialized on the first
    // matching request, not per query or during ordinary scoreboard ticks.
    private static final class CriteriaNames {
        static final List<String> ALL=build();
        private static List<String> build(){
            var names=new ArrayList<>(CUSTOM_ORDER);
            for(String color:COLORS)names.add("teamkill."+color);
            for(String color:COLORS)names.add("killedByTeam."+color);
            names.addAll(StatisticRegistry.VANILLA_26_4_1.criterionNames());
            return List.copyOf(names);
        }
    }
    /** The running stock scoreboard's suggestion owner. Objective/team
     * names are the committed fastutil-order projection. */
    public synchronized calcite.wire.PlayCommandSuggestions.Response suggestions(
            PreparedCohortService.Player player,calcite.wire.PlayCommandSuggestions.Request request,int permission) {
        return suggestions(player,request,permission,()->player==null?List.of():List.of(player));
    }
    public synchronized calcite.wire.PlayCommandSuggestions.Response suggestions(
            PreparedCohortService.Player player,calcite.wire.PlayCommandSuggestions.Request request,int permission,
            java.util.function.Supplier<List<PreparedCohortService.Player>> roster) {
        var score=calcite.command.StockScoreboardSuggestions.suggestions(request,permission,suggestionNames::names,()->CriteriaNames.ALL,
                ()->joined(roster.get()).stream().map(PreparedCohortService.Player::name).toList(),
                target->enableSuggestions(target,player,roster));
        if(score.isPresent())return score.orElseThrow();
        if(teams!=null){
            var team=calcite.command.StockTeamSuggestions.suggestions(request,permission,teams::names,StockTeamBoard.COLORS);
            if(team.isPresent())return team.orElseThrow();
        }
        return triggerSuggestions(player,request);
    }
    public synchronized calcite.wire.PlayCommandSuggestions.Response triggerSuggestions(
            PreparedCohortService.Player player,calcite.wire.PlayCommandSuggestions.Request request) {
        var command=request.command();
        int prefix=command.startsWith("/trigger ")?9:command.startsWith("trigger ")?8:-1;
        if(prefix<0||player==null)return calcite.wire.PlayCommandSuggestions.empty(request);
        String typed=command.substring(prefix);
        if(typed.indexOf(' ')>=0)return calcite.wire.PlayCommandSuggestions.empty(request);
        String remaining=typed.toLowerCase(java.util.Locale.ROOT);
        var choices=new ArrayList<String>();
        for(String name:suggestionNames.names()) {
            var score=scores.get(new ScoreKey(player.name(),name));
            if(score==null||locked(score)||!str(objectives.get(name),"CriteriaName","dummy").equals("trigger"))continue;
            String lower=name.toLowerCase(java.util.Locale.ROOT);
            if(calcite.command.StockSuggestionMatches.part(remaining,lower)&&!name.equals(typed))choices.add(name);
        }
        return calcite.command.StockSuggestionOrder.response(request,prefix,choices);
    }

    private void putScore(ScoreKey key,CompoundTag score){
        if(!holderNames.contains(key.holder)){
            queueUuidHolder(key.holder,true,teams);
            holderNames=holderNames.added(key.holder);
        }
        storeIndexedScore(key,score);
    }
    private void storeIndexedScore(ScoreKey key,CompoundTag score){
        if(scores.put(key,canonicalScore(score))==null)
            scoresByHolder.computeIfAbsent(key.holder,ignored->new LinkedHashSet<>()).add(key);
    }
    private void unindexScore(ScoreKey key){
        var owned=scoresByHolder.get(key.holder);
        if(owned==null||!owned.remove(key))throw new IllegalStateException("missing holder score index");
        if(owned.isEmpty())scoresByHolder.remove(key.holder);
    }
    private boolean removeScore(ScoreKey key){
        if(scores.remove(key)==null)return false;
        unindexScore(key);return true;
    }
    private void restoreCommitted(){
        restore(committed);
        suggestionNames=committedSuggestionNames;
        holderNames=committedHolderNames;
        pendingUuidHolders.clear();
    }
    private static int operated(String op,int a,int b){
        return switch(op){case "=","><" -> b;case "+=" -> a+b;case "-=" -> a-b;case "*=" -> a*b;
            case "/=" -> Math.floorDiv(a,b);case "%=" -> Math.floorMod(a,b);case "<" -> Math.min(a,b);default -> Math.max(a,b);};
    }
    private boolean stageOperationScore(Map<ScoreKey,CompoundTag> edits,ScoreKey key,CompoundTag score,
            int after,Tag shown,boolean fresh,boolean tracked,List<byte[]> packets)throws IOException{
        boolean displayChanged=shown!=null&&!shown.equals(score.children().get("display"));
        if(!fresh&&value(score)==after&&!displayChanged)return false;
        CompoundTag changed;
        if(!scores.containsKey(key)){
            changed=newOperationScore(key,after,shown==null?score.children().get("display"):shown);
        }else{
            changed=value(score)==after?score:with(score,"Score",new IntTag(after));
            if(displayChanged)changed=with(changed,"display",shown);
        }
        edits.put(key,changed);
        if(tracked)packets.add(new SetScore(key.holder,key.objective,after,Optional.ofNullable(changed.children().get("display")),
                formatOnWire(changed.children().get("format"))).encode());
        // Native set_value returns changed even when untracked, consuming
        // the target ScoreAccess's fresh obligation on its first set.
        return true;
    }
    private boolean touchOperationScore(Map<ScoreKey,CompoundTag> edits,ScoreKey key){
        if(edits.containsKey(key)||scores.containsKey(key))return false;
        edits.put(key,newOperationScore(key,0,null));
        return true;
    }
    private static CompoundTag newOperationScore(ScoreKey key,int value,Tag display){
        return newStaticScore(key,value,true,display,null);
    }
    private static CompoundTag newStaticScore(ScoreKey key,int value,boolean locked,Tag display,Tag format){
        // Native score_tag: default zero/unlocked fields omitted, with
        // actual JavaHashMap field order rather than unspecified Map.of.
        var fields=new HashMap<String,Tag>();
        fields.put("Name",new StringTag(key.holder));
        fields.put("Objective",new StringTag(key.objective));
        if(value!=0)fields.put("Score",new IntTag(value));
        if(locked)fields.put("Locked",new ByteTag((byte)1));
        if(display!=null)fields.put("display",display);
        if(format!=null)fields.put("format",format);
        return new CompoundTag(fields);
    }
    private static boolean ordinaryOperationTarget(String token){
        // Missing score row admission is only for the already supported
        // literal/wildcard or ordinary player-holder selection. Native UUID
        // lookup, entity ownership and other dynamic selections are not
        // approximated as new fake holders.
        if(token.equals("*")||token.equals("@a")||token.equals("@s"))return true;
        if(!token.matches("[#A-Za-z0-9_.+-]+"))return false;
        if(token.startsWith("#"))return true;
        try{java.util.UUID.fromString(token);return false;}
        catch(IllegalArgumentException notUuid){return true;}
    }
    // Native player_name/team_display_name/decorated, scoped to the
    // already loaded static team owner. Do not use a flattened name or
    // the chat route's different mixed-list representation in saved score
    // display: Component.to_nbt's exact list/type shape matters.
    private static Tag scorePlayerDisplay(PreparedCohortService.Player player,StockTeamBoard.Team team){
        return scorePlayerDisplay(player.id(),player.name(),team);
    }
    private static Tag scorePlayerDisplay(java.util.UUID uuid,String name,StockTeamBoard.Team team){
        var fields=new HashMap<String,Tag>();
        if(team==null)fields.put("text",new StringTag(name));
        else{
            var params=team.params();
            fields.put("text",new StringTag(""));
            fields.put("extra",calcite.command.BlockSavedText.list(List.of(params.prefix(),new StringTag(name),params.suffix())));
            if(team.color()!=null)fields.put("color",new StringTag(team.color()));
        }
        var click=new HashMap<String,Tag>();
        click.put("action",new StringTag("suggest_command"));click.put("command",new StringTag("/tell "+name+" "));
        fields.put("click_event",new CompoundTag(click));
        var hover=new HashMap<String,Tag>();
        hover.put("action",new StringTag("show_entity"));hover.put("id",new StringTag("minecraft:player"));
        long high=uuid.getMostSignificantBits(),low=uuid.getLeastSignificantBits();
        hover.put("uuid",new IntArrayTag(new int[]{(int)(high>>>32),(int)high,(int)(low>>>32),(int)low}));
        hover.put("name",new StringTag(name));
        fields.put("hover_event",new CompoundTag(hover));fields.put("insertion",new StringTag(name));
        return new CompoundTag(fields);
    }
    private Map<String,Tag> staticAutoDisplays(String token,List<String> selected,String objective,List<PreparedCohortService.Player> players){
        // Native wildcard always yields named_holder even for a live name,
        // and named fake/offline holders never provide shown_of.
        boolean selector=token.startsWith("@");
        if(!ordinaryOperationTarget(token)){
            // The existing player selector already resolved its actual
            // admitted roster. Accept those *existing* score rows, not
            // new missing dynamic keys, UUIDs or entity lookup authority.
            if(!selector)return null;
            for(String holder:selected)if(!scores.containsKey(new ScoreKey(holder,objective)))return null;
        }
        if(token.equals("*")||token.startsWith("#"))return Map.of();
        var names=new HashMap<String,Tag>();
        var admitted=new HashMap<String,PreparedCohortService.Player>();
        for(var player:players){
            if(admitted.putIfAbsent(player.name(),player)!=null)return null; // ambiguous view stays on old route
        }
        for(String holder:selected){
            var player=admitted.get(holder);
            if(player==null){
                if(selector)return null;
                continue; // literal offline name
            }
            if(teams==null)return null;
            var team=teams.membership(holder);
            if(team!=null&&!team.mutable())return null;
            names.put(holder,scorePlayerDisplay(player,team));
        }
        return names;
    }
    // Native record_criteria -> set_for/for_all. Only the actual
    // admitted body's stock observation can call this package-local path;
    // ordinary commands still reject write access to readonly criteria.
    synchronized List<byte[]> recordPassive(java.util.UUID id,String holder,StockPassiveScoreCriteria.Sample sample)throws IOException{
        if(passiveObjectives.isEmpty())return List.of();
        var edits=new LinkedHashMap<ScoreKey,CompoundTag>();
        var packets=new ArrayList<byte[]>();
        Tag shown=null;boolean nameResolved=false;
        for(int criterion=0;criterion<StockPassiveScoreCriteria.COUNT;criterion++){
            if(!sample.changed(criterion))continue;
            var selected=passiveObjectives.get(StockPassiveScoreCriteria.criterion(criterion));
            if(selected==null)continue;
            for(String name:selected){
                var objective=objectives.get(name);
                Tag display=null;
                if(autoUpdate(objective)){
                    if(!nameResolved){
                        nameResolved=true;
                        if(teams!=null){
                            var team=teams.membership(holder);
                            if(team==null||team.mutable())shown=scorePlayerDisplay(id,holder,team);
                        }
                    }
                    // No approximated dynamic or unsupported follow-name
                    // projection on this bounded ordinary stock owner.
                    if(shown==null)continue;
                    display=shown;
                }
                var key=new ScoreKey(holder,name);
                boolean fresh=touchOperationScore(edits,key);
                var score=edits.getOrDefault(key,scores.get(key));
                stageOperationScore(edits,key,score,sample.value(criterion),display,fresh,slots.containsValue(name),packets);
            }
        }
        // Same staged exclusive saved scoreboard owner as commands. No
        // outward body is available until the full actual cut is durable.
        if(!edits.isEmpty()){edits.forEach(this::putScore);save();}
        return List.copyOf(packets);
    }
    /** Native score_criteria(deathCount, 1, none), only after the actual
     * stock player's one accepted death transition. Ordinary command
     * selection/permission and all other event criteria are unchanged. */
    synchronized List<byte[]> recordStockDeath(java.util.UUID id,String holder)throws IOException{
        var deaths=eventObjectives.get("deathCount");
        return deaths==null?List.of():recordStockEvent(List.of(new StockEventGroup(id,holder,deaths)));
    }

    private record StockEventGroup(java.util.UUID id,String holder,LinkedHashSet<String> objectives){}
    private void addStockEventGroup(List<StockEventGroup> groups,java.util.UUID id,String holder,String criterion){
        var selected=eventObjectives.get(criterion);
        if(selected!=null)groups.add(new StockEventGroup(id,holder,selected));
    }

    /** Existing plain direct lethal player receipt; source order is total,
     * player, victim-team color on the attacker, attacker-team color on
     * the victim. Team metadata is read only from this same static owner. */
    synchronized List<byte[]> recordStockDirectPlayerKill(java.util.UUID id,String holder,java.util.UUID victimId,
            String victim)throws IOException{
        if(eventObjectives.isEmpty())return List.of();
        var groups=new ArrayList<StockEventGroup>(4);
        addStockEventGroup(groups,id,holder,"totalKillCount");
        addStockEventGroup(groups,id,holder,"playerKillCount");
        if(teams!=null){
            var killed=teams.membership(victim);
            var killer=teams.membership(holder);
            if(killed!=null&&killed.mutable()&&killed.color()!=null&&COLORS.contains(killed.color()))
                addStockEventGroup(groups,id,holder,"teamkill."+killed.color());
            if(killer!=null&&killer.mutable()&&killer.color()!=null&&COLORS.contains(killer.color()))
                addStockEventGroup(groups,victimId,victim,"killedByTeam."+killer.color());
        }
        return groups.isEmpty()?List.of():recordStockEvent(groups);
    }

    private List<byte[]> recordStockEvent(List<StockEventGroup> groups)throws IOException{
        var edits=new LinkedHashMap<ScoreKey,CompoundTag>();
        var packets=new ArrayList<byte[]>();
        Tag shown=null;boolean nameResolved=false;
        java.util.UUID displayId=null;String displayHolder=null;
        for(var group:groups){
            var id=group.id();String holder=group.holder();
            if(!id.equals(displayId)||!holder.equals(displayHolder)){
                displayId=id;displayHolder=holder;shown=null;nameResolved=false;
            }
            for(String name:group.objectives()){
                var objective=objectives.get(name);
                Tag display=null;
                if(autoUpdate(objective)){
                    if(!nameResolved){
                        nameResolved=true;
                        if(teams!=null){
                            var team=teams.membership(holder);
                            if(team==null||team.mutable())shown=scorePlayerDisplay(id,holder,team);
                        }
                    }
                    if(shown==null)continue;
                    display=shown;
                }
                var key=new ScoreKey(holder,name);
                boolean fresh=touchOperationScore(edits,key);
                var score=edits.getOrDefault(key,scores.get(key));
                stageOperationScore(edits,key,score,value(score)+1,display,fresh,slots.containsValue(name),packets);
            }
        }
        if(!edits.isEmpty()){edits.forEach(this::putScore);save();}
        return List.copyOf(packets);
    }

    private static CompoundTag newScore(String holder,String objective) {
        return new CompoundTag(Map.of("Name",new StringTag(holder),"Objective",new StringTag(objective),
                "Locked",new ByteTag((byte)1)));
    }
    private static boolean autoUpdate(CompoundTag objective){
        return switch(objective.children().get("display_auto_update")){
            case null->false;
            case ByteTag n->n.value()!=0;
            case ShortTag n->n.value()!=0;
            case IntTag n->n.value()!=0;
            case LongTag n->n.value()!=0;
            default->false;
        };
    }
    private static boolean locked(CompoundTag score) {
        return switch(score.children().get("Locked")) {
            case null -> false;
            case ByteTag n -> n.value()!=0;
            case ShortTag n -> n.value()!=0;
            case IntTag n -> n.value()!=0;
            case LongTag n -> n.value()!=0;
            default -> false;
        };
    }
    // Native ComponentUtils.formatList: literal siblings stay strings in
    // the mixed NbtOps list, while only the separators carry gray style.
    // Unlike the older flattened text, each objective keeps its own hover.
    private static Tag scoreboardList(List<Tag> values){
        if(values.isEmpty())return new StringTag("");
        if(values.size()==1)return values.getFirst();
        var parts=new ArrayList<Tag>(2*values.size()-1);
        var separator=new HashMap<String,Tag>();
        separator.put("text",new StringTag(", "));separator.put("color",new StringTag("gray"));
        Tag gray=new CompoundTag(separator);
        for(Tag value:values){
            if(!parts.isEmpty())parts.add(gray);
            parts.add(value);
        }
        var fields=new HashMap<String,Tag>();
        fields.put("text",new StringTag(""));
        fields.put("extra",calcite.command.BlockSavedText.list(parts));
        return new CompoundTag(fields);
    }
    private static CompoundTag listingHover(Tag component,String name){
        // Component.to_nbt writes contents/siblings, then style, through
        // native JavaHashMap. Keep the existing text and replace its hover.
        var fields=new HashMap<String,Tag>();
        Map<String,Tag> saved=component instanceof CompoundTag compound?compound.children():Map.of();
        // Reinsert contents and styles in source order; simply putAll on
        // an existing hash traversal can reorder colliding style keys.
        var style=List.of("color","shadow_color","bold","italic","underlined","strikethrough","obfuscated","click_event",
                "hover_event","insertion","font");
        if(component instanceof CompoundTag){
            for(var e:saved.entrySet())if(!style.contains(e.getKey())&&!e.getKey().equals("extra"))
                fields.put(e.getKey(),e.getValue());
            if(saved.containsKey("extra"))fields.put("extra",saved.get("extra"));
            for(String key:style.subList(0,8))if(saved.containsKey(key))fields.put(key,saved.get(key));
        }else if(component instanceof StringTag literal)fields.put("text",literal);
        else{
            fields.put("text",new StringTag(""));
            fields.put("extra",component);
        }
        var hover=new HashMap<String,Tag>();
        hover.put("action",new StringTag("show_text"));hover.put("value",new StringTag(name));
        fields.put("hover_event",new CompoundTag(hover));
        for(String key:style.subList(9,style.size()))if(saved.containsKey(key))fields.put(key,saved.get(key));
        return new CompoundTag(fields);
    }
    private static TranslatableText.Text listingObjective(String name,CompoundTag obj){
        Tag shown=title(obj,name);
        try{shown=StockTeamText.canonical(shown);}
        catch(IllegalArgumentException unsupported){/* retain the existing saved display */}
        return new TranslatableText.Text(new TranslatableText("chat.square_brackets",Optional.empty(),
                List.of(new TranslatableText.Text(listingHover(shown,name)))).toNbt());
    }
    private TranslatableText.Text listingHolder(String target,String holder,List<PreparedCohortService.Player> players){
        // Ordinary static holders now have the source-native component
        // shape; keep the previous dynamic listing projection otherwise.
        if(ordinaryOperationTarget(target))return scoreFeedbackHolder(target,holder,players);
        if(target.startsWith("@")){
            var exact=scoreFeedbackHolder(target,holder,players);
            if(exact.value() instanceof CompoundTag)return exact;
        }
        if(!target.startsWith("#"))for(var p:players)if(p.name().equals(holder)){
            var names=StockChatNames.context(chatData(),players,ignored->Optional.empty());
            var shown=names.player(p);
            if(shown.isPresent())return new TranslatableText.Text(listingHover(shown.orElseThrow(),holder));
        }
        return text(holder);
    }
    private TranslatableText.Text scoreFeedbackHolder(String target,String holder,List<PreparedCohortService.Player> players){
        // Native HolderFound.feedback: an already selected live static
        // player gets their shown name with feedback hover, whereas * and
        // literal fake/offline holders always remain plain. The caller has
        // already resolved selectors against only the admitted player roster.
        if(target.equals("*")||target.startsWith("#")||
                !ordinaryOperationTarget(target)&&!target.startsWith("@")||teams==null)return text(holder);
        PreparedCohortService.Player picked=null;
        for(var player:players)if(player.name().equals(holder)){
            if(picked!=null)return text(holder);
            picked=player;
        }
        if(picked==null)return text(holder);
        var team=teams.membership(holder);
        if(team!=null&&!team.mutable())return text(holder);
        return new TranslatableText.Text(listingHover(scorePlayerDisplay(picked,team),holder));
    }
    private Optional<List<byte[]>> trigger(String command,int permission,boolean feedback,
            PreparedCohortService.Player source,List<PreparedCohortService.Player> players,
            PreparedCohortService.CommandAccess access)throws IOException {
        if(!StockCommandInput.valid(command,permission))return Optional.empty();
        if(source==null||players.stream().noneMatch(p->p.id().equals(source.id())))
            return reply(true,true,"permissions.requires.player");
        var input=new StockCommandInput(command);
        input.take();
        String name=input.take();
        String action=input.more()?input.take():"simple";
        int amount=action.equals("simple")?1:Integer.parseInt(input.take());
        if(input.more()||!List.of("simple","add","set").contains(action))return Optional.empty();
        var objective=objectives.get(name);
        if(objective==null)return reply(true,true,"arguments.objective.notFound",text(name));
        if(!str(objective,"CriteriaName","dummy").equals("trigger"))
            return reply(true,true,"commands.trigger.failed.invalid");
        var key=new ScoreKey(source.name(),name);
        var score=scores.get(key);
        if(score==null||locked(score))return reply(true,true,"commands.trigger.failed.unprimed");
        int before=value(score);
        int after=action.equals("set")?amount:before+amount;
        var updated=with(with(score,"Locked",new ByteTag((byte)1)),"Score",new IntTag(after));
        boolean autoUpdate=autoUpdate(objective);
        if(autoUpdate) {
            var shown=StockChatNames.context(chatData(),players,p->Optional.empty()).player(source);
            if(shown.isPresent())updated=with(updated,"display",shown.orElseThrow());
        }
        boolean changed=after!=before||!java.util.Objects.equals(score.children().get("display"),updated.children().get("display"));
        putScore(key,updated);
        save();
        if(changed&&tracked().contains(name))
            access.broadcast(List.of(new SetScore(source.name(),name,after,
                    Optional.ofNullable(updated.children().get("display")),formatOnWire(updated.children().get("format"))).encode()));
        var formatted=listingObjective(name,objective);
        return action.equals("simple")?reply(feedback,false,"commands.trigger.simple.success",formatted):
                reply(feedback,false,"commands.trigger."+action+".success",formatted,number(amount));
    }
    private static TranslatableText.Text teamShown(StockTeamBoard.Team t){
        var fields=new LinkedHashMap<String,Tag>();
        if(t.display() instanceof CompoundTag c)fields.putAll(c.children());else fields.put("text",t.display());
        fields.put("insertion",new StringTag(t.name()));
        fields.put("hover_event",new CompoundTag(Map.of("action",new StringTag("show_text"),"value",new StringTag(t.name()))));
        var out=new LinkedHashMap<String,Tag>();
        out.put("translate",new StringTag("chat.square_brackets"));
        out.put("with",new ListTag(10,List.of(new CompoundTag(fields))));
        if(t.color()!=null)out.put("color",new StringTag(t.color()));
        return new TranslatableText.Text(new CompoundTag(out));
    }
    private static Tag formattedList(List<Tag> values){
        if(values.isEmpty())return new StringTag("");
        if(values.size()==1)return values.getFirst();
        var parts=new ArrayList<Tag>();
        for(Tag value:values){
            if(!parts.isEmpty())parts.add(new CompoundTag(Map.of("text",new StringTag(", "),"color",new StringTag("gray"))));
            parts.add(value instanceof StringTag?new CompoundTag(Map.of("text",value)):value);
        }
        return new CompoundTag(Map.of("text",new StringTag(""),"extra",new ListTag(10,parts)));
    }
    private List<String> teamHolders(String token,PreparedCohortService.Player source,List<PreparedCohortService.Player> players){
        if(token.startsWith("@")){
            if(source==null||token.length()<2||token.charAt(1)=='e'||token.charAt(1)=='n')
                throw new StockPlayerSelectors.UnsupportedOption("team entity target");
            return StockPlayerSelectors.select(token,source,players).stream().map(PreparedCohortService.Player::name).toList();
        }
        if(token.equals("*"))return holderNames.ascending();
        if(token.startsWith("\"")||token.startsWith("'"))throw new StockPlayerSelectors.UnsupportedOption("quoted team holder");
        // UUID holder resolution needs native resident-owner lookup. Do not
        // silently treat a potential resident as an offline name.
        try{java.util.UUID.fromString(token);throw new StockPlayerSelectors.UnsupportedOption("team UUID holder");}
        catch(IllegalArgumentException notUuid){}
        if(!token.startsWith("#"))for(var p:players)if(p.name().equalsIgnoreCase(token))return List.of(p.name());
        return List.of(token);
    }
    private TranslatableText.Text teamHolderShown(String holder,List<PreparedCohortService.Player> players){
        for(var p:players)if(p.name().equals(holder)){
            var names=StockChatNames.context(chatData(),players,ignored->Optional.empty());
            return new TranslatableText.Text(names.player(p).orElseGet(()->new StringTag(holder)));
        }
        return text(holder);
    }
    private static byte[] teamPacket(String name,calcite.wire.PlayTeamPackets.Action action)throws IOException{
        return new calcite.wire.PlayTeamPackets.Team(name,action).encode();
    }
    /** Only internal conversion of an actual removed resident. No command
     * parser, additional permissions, or guest team mutation authority. */
    synchronized boolean ordinaryMobTeam(UUID id,String expected){
        if(teams==null)return false;
        var team=teams.membership(id.toString());
        return expected==null?team==null:team!=null&&team.mutable()&&team.name().equals(expected);
    }
    /** Canonical nonplayer destruction receipt. Native uuid_holders includes
     * aliases of this UUID, but entity_removed erases only Uuid.to_string().
     * Query the already-indexed canonical holder directly: O(1), no board
     * scan or UUID string parsing of unrelated names. Empty retained holder
     * membership counts even after the last objective was removed. */
    synchronized boolean hasStockDestroyedHolder(UUID id){
        if(!uuidHolders.has(id))return false;
        String name=id.toString();
        return holderNames.contains(name)||teams!=null&&teams.membership(name)!=null;
    }
    synchronized List<byte[]> finishStockDestroyedHolder(UUID id)throws IOException{
        if(!hasStockDestroyedHolder(id)||teams==null)return List.of();
        var team=teams.membership(id.toString());
        // Do not rewrite a team with policies unsupported by the Java owner.
        if(team!=null&&!team.mutable())return List.of();
        return finishStockMobSplit(id,team==null?null:team.name(),List.of());
    }
    synchronized List<byte[]> finishStockMobSplit(UUID parent,String expected,List<UUID> children)throws IOException{
        if(!ordinaryMobTeam(parent,expected)||children.contains(parent)||new HashSet<>(children).size()!=children.size())
            throw new IOException("stock mob team conversion changed");
        String name=parent.toString();
        var team=teams.membership(name);
        for(var child:children)if(teams.membership(child.toString())!=null||scoresByHolder.containsKey(child.toString()))
            throw new IOException("stock mob child scoreboard identity already used");
        boolean hadScores=holderNames.contains(name);
        if(team==null&&!hadScores)return List.of();
        var next=new StockTeamBoard(teams);
        var packets=new ArrayList<byte[]>();
        if(team!=null&&!children.isEmpty()){
            // Native split_cubes -> convert_team: join the first new
            // member, then remove the old one, then join each later child.
            for(var child:children){
                String born=child.toString();
                next.addMember(team.name(),born);
                packets.add(teamPacket(team.name(),new calcite.wire.PlayTeamPackets.AddPlayers(List.of(born))));
                if(next.membership(name)!=null){
                    next.removeMember(team.name(),name);
                    packets.add(teamPacket(team.name(),new calcite.wire.PlayTeamPackets.RemovePlayers(List.of(name))));
                }
            }
        }
        // Native entity_removed after split conversion: clear the dead
        // entity's own scores; only broadcast if an objective is tracked.
        if(hadScores){
            var held=scoresByHolder.get(name);
            if(held!=null)for(var key:List.copyOf(held))removeScore(key);
            if(!tracked().isEmpty())packets.add(new ResetScore(name,Optional.empty()).encode());
        }
        if(team!=null&&children.isEmpty()){
            next.removeMember(team.name(),name);
            packets.add(teamPacket(team.name(),new calcite.wire.PlayTeamPackets.RemovePlayers(List.of(name))));
        }
        if(hadScores){
            holderNames=holderNames.removed(name);
            // Native parent team was removed before its score membership is
            // retired. The staged team owner has already settled that order.
            queueUuidHolder(name,false,next);
        }
        commitTeams(next,packets,ignored->{});
        return List.copyOf(packets);
    }
    private void commitTeams(StockTeamBoard next,List<byte[]> packets,PreparedCohortService.CommandAccess access)throws IOException{
        commitTeams(next,packets,access::broadcast);
    }
    @FunctionalInterface private interface TeamPublisher {void accept(List<byte[]> packets)throws IOException;}
    private void commitTeams(StockTeamBoard next,List<byte[]> packets,TeamPublisher publish)throws IOException{
        Tag packed=next.packed();
        var colors=locatorColors(packed);
        if(packed==null)other.remove("Teams");else other.put("Teams",packed);
        // Native team join leaves the old team first, even a same-team
        // rejoin. A holder with a score stays counted through both steps.
        var teamChanges=new ArrayList<StockScoreboardUuidIndex.Change>();
        for(var change:next.takeUuidMemberChanges())if(!committedHolderNames.contains(change.name()))
            teamChanges.add(change.change());
        if(!teamChanges.isEmpty())pendingUuidHolders.addAll(0,teamChanges);
        save(); // if refused, restore() reinstalls the prior raw saved data
        teams=next;
        locatorColors=colors;
        if(!packets.isEmpty())publish.accept(List.copyOf(packets));
    }
    private Optional<List<byte[]>> executeTeam(String command,boolean feedback,PreparedCohortService.Player source,
            List<PreparedCohortService.Player> players,PreparedCohortService.CommandAccess access)throws IOException{
        if(teams==null)return Optional.empty();
        var in=new StockCommandInput(command);in.take();String verb=in.take();
        try{
            if(verb.equals("list")&&!in.more()){
                var names=teams.names();
                if(names.isEmpty())return reply(feedback,false,"commands.team.list.teams.empty");
                var shown=names.stream().map(n->teamShown(teams.team(n)).value()).toList();
                return reply(feedback,false,"commands.team.list.teams.success",number(names.size()),new TranslatableText.Text(formattedList(shown)));
            }
            var next=new StockTeamBoard(teams);
            var packets=new ArrayList<byte[]>();
            if(verb.equals("leave")){
                String token=in.take();var holders=teamHolders(token,source,players);
                if(holders.isEmpty())return reply(true,true,token.equals("*")?"argument.scoreHolder.empty":"argument.entity.notfound.entity");
                // Preflight every old team before any staged edits.
                for(String member:holders){var t=teams.membership(member);if(t!=null&&!t.mutable())return Optional.empty();}
                var left=new ArrayList<String>();
                for(String member:holders){
                    var old=next.membership(member);if(old==null)continue;
                    next.removeMember(old.name(),member);left.add(member);
                    packets.add(teamPacket(old.name(),new calcite.wire.PlayTeamPackets.RemovePlayers(List.of(member))));
                }
                if(!left.isEmpty())commitTeams(next,packets,access);
                return left.size()==1?reply(feedback,false,"commands.team.leave.success.single",teamHolderShown(left.getFirst(),players)):
                        reply(feedback,false,"commands.team.leave.success.multiple",number(left.size()));
            }
            String name=in.take();var t=teams.team(name);
            if(verb.equals("add")){
                Tag display=in.more()?StockTeamText.read(in.take()):new StringTag(name);
                if(in.more())return Optional.empty();
                if(t!=null)return reply(true,true,"commands.team.add.duplicate");
                var made=next.create(name);
                packets.add(teamPacket(name,new calcite.wire.PlayTeamPackets.Add(made.params(),List.of())));
                // Native first adds the default team, then updates the display.
                next.visual(name,"DisplayName",display);var updated=next.team(name);
                packets.add(teamPacket(name,new calcite.wire.PlayTeamPackets.Update(updated.params())));
                commitTeams(next,packets,access);
                return reply(feedback,false,"commands.team.add.success",teamShown(updated));
            }
            if(t==null)return reply(true,true,"team.notFound",text(name));
            if(verb.equals("list")){
                var members=new ArrayList<>(t.members().names());members.sort(String::compareTo);
                if(members.isEmpty())return reply(feedback,false,"commands.team.list.members.empty",teamShown(t));
                var components=members.stream().map(n->(Tag)new CompoundTag(Map.of("text",new StringTag(n),"color",new StringTag("green")))).toList();
                return reply(feedback,false,"commands.team.list.members.success",teamShown(t),number(members.size()),new TranslatableText.Text(formattedList(components)));
            }
            if(!t.mutable())return Optional.empty();
            switch(verb){
                case "remove" -> {
                    next.remove(name);packets.add(teamPacket(name,calcite.wire.PlayTeamPackets.Remove.INSTANCE));
                    commitTeams(next,packets,access);
                    return reply(feedback,false,"commands.team.remove.success",teamShown(t));
                }
                case "empty" -> {
                    var members=t.members().names();
                    if(members.isEmpty())return reply(true,true,"commands.team.empty.unchanged");
                    for(String member:members){
                        next.removeMember(name,member);packets.add(teamPacket(name,new calcite.wire.PlayTeamPackets.RemovePlayers(List.of(member))));
                    }
                    commitTeams(next,packets,access);
                    return reply(feedback,false,"commands.team.empty.success",number(members.size()),teamShown(t));
                }
                case "join" -> {
                    List<String> holders;String token=null;
                    if(in.more()){
                        token=in.take();holders=teamHolders(token,source,players);
                    }else{
                        if(source==null||players.stream().noneMatch(p->p.id().equals(source.id())))
                            return reply(true,true,"permissions.requires.entity");
                        holders=List.of(source.name());
                    }
                    if(holders.isEmpty())return reply(true,true,"*".equals(token)?"argument.scoreHolder.empty":"argument.entity.notfound.entity");
                    for(String member:holders){var old=teams.membership(member);if(old!=null&&!old.mutable())return Optional.empty();}
                    for(String member:holders){
                        var old=next.membership(member);
                        if(old!=null){next.removeMember(old.name(),member);packets.add(teamPacket(old.name(),new calcite.wire.PlayTeamPackets.RemovePlayers(List.of(member))));}
                        next.addMember(name,member);packets.add(teamPacket(name,new calcite.wire.PlayTeamPackets.AddPlayers(List.of(member))));
                    }
                    commitTeams(next,packets,access);
                    return holders.size()==1?reply(feedback,false,"commands.team.join.success.single",teamHolderShown(holders.getFirst(),players),teamShown(t)):
                            reply(feedback,false,"commands.team.join.success.multiple",number(holders.size()),teamShown(t));
                }
                case "modify" -> {
                    String option=in.take();
                    if(List.of("displayName","prefix","suffix").contains(option)){
                        Tag visual=StockTeamText.read(in.take());
                        if(in.more())return Optional.empty();
                        String field=switch(option){
                            case "displayName"->"DisplayName";
                            case "prefix"->"MemberNamePrefix";
                            default ->"MemberNameSuffix";
                        };
                        if(option.equals("displayName")&&visual.equals(t.display()))
                            return reply(true,true,"commands.team.option.name.unchanged");
                        next.visual(name,field,visual);var updated=next.team(name);
                        packets.add(teamPacket(name,new calcite.wire.PlayTeamPackets.Update(updated.params())));
                        commitTeams(next,packets,access);
                        return option.equals("displayName")?reply(feedback,false,"commands.team.option.name.success",teamShown(updated)):
                                reply(feedback,false,"commands.team.option."+option+".success",new TranslatableText.Text(visual));
                    }
                    if(!option.equals("color"))return Optional.empty();
                    String color=in.take();if(color.equals("reset"))color=null;
                    else if(!StockTeamBoard.COLORS.contains(color))return Optional.empty();
                    if(java.util.Objects.equals(color,t.color()))return reply(true,true,"commands.team.option.color.unchanged");
                    next.color(name,color);var updated=next.team(name);
                    packets.add(teamPacket(name,new calcite.wire.PlayTeamPackets.Update(updated.params())));
                    commitTeams(next,packets,access);
                    return color==null?reply(feedback,false,"commands.team.option.color.clear.success",teamShown(updated)):
                            reply(feedback,false,"commands.team.option.color.success",teamShown(updated),text(color));
                }
                default -> {return Optional.empty();}
            }
        }catch(IllegalArgumentException|StockPlayerSelectors.UnsupportedOption unsupported){return Optional.empty();}
    }
    private Optional<List<byte[]>> scoreVisual(StockCommandInput in,boolean feedback,PreparedCohortService.Player source,
            List<PreparedCohortService.Player> players,PreparedCohortService.CommandAccess access)throws IOException{
        String field=in.take(),target=in.take(),name=in.take();
        boolean isName=field.equals("name");
        if(!isName&&!field.equals("numberformat"))return Optional.empty();
        Tag visual=isName?(in.more()?StockTeamText.read(in.take()):null):StockScoreVisual.format(in);
        if(in.more())return Optional.empty();
        var who=holders(target,source,players);
        if(who.isEmpty())return reply(true,true,target.equals("*")?"argument.scoreHolder.empty":"argument.entity.notfound.entity");
        var obj=objectives.get(name);
        if(obj==null)return reply(true,true,"arguments.objective.notFound",text(name));
        String key=isName?"display":"format";
        var edits=new LinkedHashMap<ScoreKey,CompoundTag>();
        var packets=new ArrayList<byte[]>();
        boolean tracked=tracked().contains(name);
        for(String h:who){
            var scoreKey=new ScoreKey(h,name);
            var before=edits.getOrDefault(scoreKey,scores.get(scoreKey));
            boolean fresh=before==null;
            if(fresh)before=with(newScore(h,name),"Score",null);
            if(isName&&!fresh&&java.util.Objects.equals(before.children().get(key),visual))continue;
            var next=fresh?newStaticScore(scoreKey,0,true,isName?visual:null,isName?null:visual):with(before,key,visual);
            edits.put(scoreKey,next);
            if(tracked)packets.add(new SetScore(h,name,value(next),Optional.ofNullable(next.children().get("display")),
                    formatOnWire(next.children().get("format"))).encode());
        }
        edits.forEach(this::putScore);
        save();
        if(!packets.isEmpty())access.broadcast(List.copyOf(packets));
        String message="commands.scoreboard.players.display."+(isName?"name":"numberFormat")+
                (visual==null?".clear":".set")+".success."+(who.size()==1?"single":"multiple");
        TranslatableText.Argument holder=who.size()==1?scoreFeedbackHolder(target,who.getFirst(),players):number(who.size());
        var shown=listingObjective(name,obj);
        return isName&&visual!=null?reply(feedback,false,message,new TranslatableText.Text(visual),holder,shown):
                reply(feedback,false,message,holder,shown);
    }
    // Native ScoreboardAction.Get returns the actual signed i32, including
    // successful zero. The existing packet-only dispatcher must not infer
    // that value from feedback, which can be disabled or localized.
    record ScoreGetOutcome(boolean success,int result,List<byte[]> packets) {}
    private record FixedGet(String holder,String objective) {}
    private static Optional<FixedGet> fixedGet(String command,int permission)throws IOException{
        if(permission<2||permission>4||!command.startsWith("scoreboard players get ")
                ||!StockCommandInput.valid(command,permission))return Optional.empty();
        var in=new StockCommandInput(command);in.take();in.take();in.take();
        String holder=in.take(),objective=in.take();
        // Only literal fake holders are independent of the player/selector
        // view. No new selection, entity or scoreboard mutation is admitted.
        if(in.more()||!holder.matches("#[A-Za-z0-9_.+-]+"))return Optional.empty();
        return Optional.of(new FixedGet(holder,objective));
    }
    static boolean canGetFixed(String command,int permission)throws IOException{return fixedGet(command,permission).isPresent();}
    synchronized Optional<ScoreGetOutcome> getFixedOutcome(String command,int permission,boolean feedback)throws IOException{
        var query=fixedGet(command,permission);
        return query.isEmpty()?Optional.empty():Optional.of(getScore(query.get().holder,query.get().objective,feedback));
    }
    private ScoreGetOutcome getScore(String holder,String objective,boolean feedback)throws IOException{
        return getScore(holder,objective,feedback,text(holder));
    }
    private ScoreGetOutcome getScore(String holder,String objective,boolean feedback,TranslatableText.Text holderFeedback)throws IOException{
        var obj=objectives.get(objective);
        if(obj==null)return new ScoreGetOutcome(false,0,
                reply(true,true,"arguments.objective.notFound",text(objective)).orElseThrow());
        var score=scores.get(new ScoreKey(holder,objective));
        if(score==null)return new ScoreGetOutcome(false,0,
                reply(true,true,"commands.scoreboard.players.get.null",text(objective),holderFeedback).orElseThrow());
        int number=value(score);
        return new ScoreGetOutcome(true,number,reply(feedback,false,"commands.scoreboard.players.get.success",
                holderFeedback,number(number),listingObjective(objective,obj)).orElseThrow());
    }
    public synchronized Optional<List<byte[]>> execute(String command,int permission,boolean feedback,PreparedCohortService.Player source,
            List<PreparedCohortService.Player> players,PreparedCohortService.CommandAccess access)throws IOException {
        if(permission<0||permission>4)return Optional.empty();
        if(command.startsWith("trigger "))return trigger(command,permission,feedback,source,players,access);
        if(permission<2||(!command.startsWith("scoreboard ")&&!command.startsWith("team ")))return Optional.empty();
        if(!StockCommandInput.valid(command,permission))return Optional.empty();
        if(command.startsWith("team "))return executeTeam(command,feedback,source,players,access);
        var in=new StockCommandInput(command);in.take();
        String group=in.take(),verb=in.take();
        var previous=tracked();
        try {
            if(group.equals("objectives")) {
                if(verb.equals("list")){
                    if(objectives.isEmpty())return reply(feedback,false,"commands.scoreboard.objectives.list.empty");
                    if(!feedback)return Optional.of(List.of());
                    // Native all_objectives traverses the objective hash
                    // table, not insertion order. Each title is formatted.
                    var names=suggestionNames.names();
                    var shown=new ArrayList<Tag>(names.size());
                    for(String name:names)shown.add(listingObjective(name,objectives.get(name)).value());
                    return reply(true,false,"commands.scoreboard.objectives.list.success",number(names.size()),
                            new TranslatableText.Text(scoreboardList(shown)));
                }
                if(verb.equals("setdisplay")) {
                    String slotName=in.take();var display=slot(slotName);
                    if(display==null)return Optional.empty();
                    String name=in.more()?in.take():null;
                    if(name!=null&&!objectives.containsKey(name))return reply(true,true,"arguments.objective.notFound",text(name));
                    if(java.util.Objects.equals(slots.get(display),name))return reply(true,true,name==null?
                            "commands.scoreboard.objectives.display.alreadyEmpty":"commands.scoreboard.objectives.display.alreadySet");
                    var staged=new LinkedHashMap<>(slots);
                    var packets=new ArrayList<byte[]>();
                    changeDisplay(staged,display,name,packets);
                    installDisplay(staged);save();
                    if(!packets.isEmpty())access.broadcast(List.copyOf(packets));
                    return name==null?reply(feedback,false,"commands.scoreboard.objectives.display.cleared",text(slotName)):
                            reply(feedback,false,"commands.scoreboard.objectives.display.set",text(slotName),
                                    new TranslatableText.Text(title(objectives.get(name),name)));
                }
                String name=in.take();
                if(verb.equals("add")) {
                    String criteria=in.take();
                    if(!criterion(criteria))return reply(true,true,"argument.criteria.invalid",text(criteria));
                    if(objectives.containsKey(name))return reply(true,true,"commands.scoreboard.objectives.add.duplicate");
                    Tag title=in.more()?component(in.take()):new StringTag(name);
                    var made=newObjective(name,criteria,title);
                    objectives.put(name,made);
                    indexPassiveObjective(name,made);
                    suggestionNames=suggestionNames.added(name);
                    save(); // native creates an untracked objective silently
                    return reply(feedback,false,"commands.scoreboard.objectives.add.success",listingObjective(name,made));
                }
                var obj=objectives.get(name);
                if(obj==null)return reply(true,true,"arguments.objective.notFound",text(name));
                if(verb.equals("remove")) {
                    // Native remove first clears the displaying slots in
                    // protocol slot order, finally stopping that objective.
                    // Build packets while the old objective is still owned.
                    var staged=new LinkedHashMap<>(slots);var packets=new ArrayList<byte[]>();
                    for(var s:TRACKING_SLOTS)if(name.equals(staged.get(s)))changeDisplay(staged,s,null,packets);
                    objectives.remove(name);removePassiveObjective(name,obj);scores.keySet().removeIf(k->{
                        if(!k.objective.equals(name))return false;
                        unindexScore(k);return true;
                    });installDisplay(staged);
                    suggestionNames=suggestionNames.removed(name);
                    save();if(!packets.isEmpty())access.broadcast(List.copyOf(packets));
                    return reply(feedback,false,"commands.scoreboard.objectives.remove.success",listingObjective(name,obj));
                }
                if(verb.equals("modify")) {
                    String field=in.take();
                    String arg=field.equals("numberformat")?null:in.take();
                    CompoundTag next;
                    if(field.equals("displayname")){
                        Tag shown=component(arg);
                        if(shown.equals(title(obj,name)))return Optional.of(List.of());
                        next=with(obj,"DisplayName",shown);
                    }else if(field.equals("rendertype")&&(arg.equals("hearts")||arg.equals("integer"))){
                        boolean hearts=arg.equals("hearts");
                        if(hearts==str(obj,"RenderType","").equals("hearts"))return Optional.of(List.of());
                        next=with(obj,"RenderType",hearts?new StringTag("hearts"):null);
                    }else if(field.equals("displayautoupdate")){
                        boolean enabled=arg.equals("true");
                        if(enabled==autoUpdate(obj))return Optional.of(List.of());
                        next=with(obj,"display_auto_update",enabled?new ByteTag((byte)1):null);
                    }else if(field.equals("numberformat")){
                        next=with(obj,"format",StockScoreVisual.format(in));
                    }else return Optional.empty();
                    if(in.more())return Optional.empty();
                    // Native onObjectiveChanged sends one Update only to tracked
                    // objectives, even if a number format is unchanged.
                    byte[] packet=previous.contains(name)?new SetObjective(name,new Update(view(name,next))).encode():null;
                    objectives.put(name,next);save();
                    if(packet!=null)access.broadcast(List.of(packet));
                    if(field.equals("displayname"))return reply(feedback,false,"commands.scoreboard.objectives.modify.displayname",text(name),listingObjective(name,next));
                    if(field.equals("rendertype"))return reply(feedback,false,"commands.scoreboard.objectives.modify.rendertype",listingObjective(name,next));
                    if(field.equals("numberformat"))return reply(feedback,false,"commands.scoreboard.objectives.modify.objectiveFormat."+(next.children().containsKey("format")?"set":"clear"),text(name));
                    return reply(feedback,false,"commands.scoreboard.objectives.modify.displayAutoUpdate."+(arg.equals("true")?"enable":"disable"),text(name),listingObjective(name,next));
                }
                return Optional.empty();
            }
            if(!group.equals("players"))return Optional.empty();
            if(verb.equals("list")&&!in.more()) {
                var names=holderNames.ascending();
                if(names.isEmpty())return reply(feedback,false,"commands.scoreboard.players.list.empty");
                if(!feedback)return Optional.of(List.of());
                return reply(true,false,"commands.scoreboard.players.list.success",number(names.size()),
                        new TranslatableText.Text(scoreboardList(names.stream().map(n->(Tag)new StringTag(n)).toList())));
            }
            if(verb.equals("display"))return scoreVisual(in,feedback,source,players,access);
            String target=in.take();
            if(target.equals("*")&&(verb.equals("list")||verb.equals("get")))
                return reply(true,true,"argument.scoreHolder.empty");
            var who=holders(target,source,players);
            if(who.isEmpty())return reply(true,true,target.equals("*")?"argument.scoreHolder.empty":"argument.entity.notfound.entity");
            if(verb.equals("list")) {
                String h=who.getFirst();
                var entries=scoresByHolder.get(h);
                if(!feedback)return Optional.of(List.of());
                var shown=listingHolder(target,h,players);
                if(entries==null||entries.isEmpty())return reply(true,false,"commands.scoreboard.players.list.entity.empty",shown);
                // Native listPlayerScores emits one header followed by
                // each objective/value pair in the holder's LinkedMap
                // order. The owner-local index is that same live order.
                var packets=new ArrayList<byte[]>(entries.size()+1);
                packets.addAll(reply(true,false,"commands.scoreboard.players.list.entity.success",shown,number(entries.size())).orElseThrow());
                for(var entry:entries){
                    var objective=listingObjective(entry.objective,objectives.get(entry.objective));
                    packets.addAll(reply(true,false,"commands.scoreboard.players.list.entity.entry",objective,number(value(scores.get(entry)))).orElseThrow());
                }
                return Optional.of(List.copyOf(packets));
            }
            String name=in.more()?in.take():null;
            var obj=name==null?null:objectives.get(name);
            if(name!=null&&obj==null)return reply(true,true,"arguments.objective.notFound",text(name));
            if(verb.equals("reset")) {
                // Native reset_all/reset_one: a holder losing its last
                // score sends ResetScore(holder, none) iff any objective
                // is tracked. Otherwise only a removed tracked score is
                // sent. A retained empty holder is a real membership
                // cut after ordinary objective removal; native also
                // removes that holder and sends all when one is shown.
                var packets=new ArrayList<byte[]>();
                if(!previous.isEmpty()){
                    var seen=new java.util.HashSet<String>();
                    for(String h:who){
                        var keys=scoresByHolder.get(h);
                        if(!seen.add(h))continue;
                        if(keys==null){
                            if(holderNames.contains(h))packets.add(new ResetScore(h,Optional.empty()).encode());
                        }else if(name==null)packets.add(new ResetScore(h,Optional.empty()).encode());
                        else if(scores.containsKey(new ScoreKey(h,name))){
                            if(keys.size()==1)packets.add(new ResetScore(h,Optional.empty()).encode());
                            else if(previous.contains(name))packets.add(new ResetScore(h,Optional.of(name)).encode());
                        }
                    }
                }
                int count=0;boolean membershipChanged=false;
                for(String h:who) {
                    if(name==null){
                        var keys=scoresByHolder.get(h);
                        if(keys!=null)for(var key:List.copyOf(keys)){if(removeScore(key))count++;}
                    }else if(removeScore(new ScoreKey(h,name)))count++;
                    if(holderNames.contains(h)&&(name==null||!scoresByHolder.containsKey(h))){
                        holderNames=holderNames.removed(h);queueUuidHolder(h,false,teams);membershipChanged=true;
                    }
                }
                // save() also commits a membership-only removal without
                // rewriting the identical physical saved-data image.
                if(count!=0||membershipChanged)save();
                if(!packets.isEmpty())access.broadcast(List.copyOf(packets));

                if(name==null)return who.size()==1?reply(feedback,false,"commands.scoreboard.players.reset.all.single",scoreFeedbackHolder(target,who.getFirst(),players)):
                        reply(feedback,false,"commands.scoreboard.players.reset.all.multiple",number(who.size()));
                return who.size()==1?reply(feedback,false,"commands.scoreboard.players.reset.specific.single",listingObjective(name,obj),scoreFeedbackHolder(target,who.getFirst(),players)):
                        reply(feedback,false,"commands.scoreboard.players.reset.specific.multiple",listingObjective(name,obj),number(who.size()));
            }
            if(name==null)return Optional.empty();
            if(verb.equals("get"))return Optional.of(getScore(who.getFirst(),name,feedback,
                    scoreFeedbackHolder(target,who.getFirst(),players)).packets());
            if(verb.equals("enable")) {
                if(!str(obj,"CriteriaName","dummy").equals("trigger"))return reply(true,true,"commands.scoreboard.players.enable.invalid");
                // Native unlock sends a ScoreSent only for a just-created
                // tracked score. Unlocking an existing score just changes
                // persisted Locked, even if its objective is shown.
                var edits=new LinkedHashMap<ScoreKey,CompoundTag>();
                var packets=new ArrayList<byte[]>();
                boolean tracked=previous.contains(name);
                for(String h:who) {
                    var key=new ScoreKey(h,name);var score=edits.getOrDefault(key,scores.get(key));
                    if(score!=null&&!locked(score))continue;
                    boolean fresh=score==null;
                    if(fresh)score=newScore(h,name);
                    var next=fresh?newStaticScore(key,0,false,null,null):with(score,"Locked",null);
                    edits.put(key,next);
                    if(fresh&&tracked)packets.add(new SetScore(h,name,value(next),
                            Optional.ofNullable(next.children().get("display")),formatOnWire(next.children().get("format"))).encode());
                }
                int changed=edits.size();
                if(changed==0)return reply(true,true,"commands.scoreboard.players.enable.failed");
                edits.forEach(this::putScore);save();
                if(!packets.isEmpty())access.broadcast(List.copyOf(packets));
                return changed==1?reply(feedback,false,"commands.scoreboard.players.enable.success.single",listingObjective(name,obj),
                        scoreFeedbackHolder(target,edits.keySet().iterator().next().holder,players)):
                        reply(feedback,false,"commands.scoreboard.players.enable.success.multiple",listingObjective(name,obj),number(changed));
            }
            if(verb.equals("operation")) {
                String op=in.take(),from=in.take(),fromName=in.take();
                var fromObj=objectives.get(fromName);
                if(fromObj==null)return reply(true,true,"arguments.objective.notFound",text(fromName));
                var sources=holders(from,source,players);
                if(sources.isEmpty())return reply(true,true,from.equals("*")?"argument.scoreHolder.empty":"argument.entity.notfound.entity");
                if(READ_ONLY.contains(str(obj,"CriteriaName","dummy"))||op.equals("><")&&READ_ONLY.contains(str(fromObj,"CriteriaName","dummy")))
                    return reply(true,true,"commands.scoreboard.objectives.modify.readonly",text(name));
                if(!List.of("=","+=","-=","*=","/=","%=","<",">","><").contains(op))return Optional.empty();
                int total=0;
                // Native touch creates a locked zero target before the
                // loop, then a locked zero source for each missing source
                // access. Admitted ordinary static writable holders use
                // that path; missing read-only or dynamic holder keys
                // retain their earlier admission. Auto-update follows
                // only the already admitted static player display.
                boolean ordinaryMissing=ordinaryOperationTarget(target)&&ordinaryOperationTarget(from)
                        &&!READ_ONLY.contains(str(fromObj,"CriteriaName","dummy"))
                        &&(!target.equals("*")||who.stream().allMatch(h->scores.containsKey(new ScoreKey(h,name))||ordinaryOperationTarget(h)))
                        &&(!from.equals("*")||sources.stream().allMatch(h->scores.containsKey(new ScoreKey(h,fromName))||ordinaryOperationTarget(h)));
                boolean admittedKeys=ordinaryMissing||who.stream().allMatch(h->scores.containsKey(new ScoreKey(h,name)))
                        &&sources.stream().allMatch(h->scores.containsKey(new ScoreKey(h,fromName)));
                boolean swap=op.equals("><");
                // A source that is only read never runs set_value, hence
                // does not resolve or update its auto-display.
                Map<String,Tag> targetDisplays=autoUpdate(obj)?staticAutoDisplays(target,who,name,players):Map.of();
                Map<String,Tag> sourceDisplays=swap&&autoUpdate(fromObj)?staticAutoDisplays(from,sources,fromName,players):Map.of();
                boolean delta=admittedKeys&&targetDisplays!=null&&sourceDisplays!=null;
                if(delta){
                    var edits=new LinkedHashMap<ScoreKey,CompoundTag>();
                    var packets=new ArrayList<byte[]>();
                    boolean targetTracked=previous.contains(name),sourceTracked=previous.contains(fromName);
                    for(String h:who){
                        var targetKey=new ScoreKey(h,name);
                        boolean fresh=touchOperationScore(edits,targetKey);
                        for(String s:sources){
                            var sourceKey=new ScoreKey(s,fromName);
                            boolean sourceFresh=touchOperationScore(edits,sourceKey);
                            var targetScore=edits.getOrDefault(targetKey,scores.get(targetKey));
                            var sourceScore=edits.getOrDefault(sourceKey,scores.get(sourceKey));
                            int a=value(targetScore),b=value(sourceScore);
                            // Native detects a failed division here. The
                            // existing Java durable rollback fence is
                            // stronger: no staged score or packet escapes.
                            if((op.equals("/=")||op.equals("%="))&&b==0)return reply(true,true,"arguments.operation.div0");
                            int after=operated(op,a,b);
                            // Native swaps target first, then source; every
                            // changed, shown result is delivered in that
                            // iteration order, even for repeated holders.
                            boolean sent=stageOperationScore(edits,targetKey,targetScore,after,targetDisplays.get(h),fresh,targetTracked,packets);
                            fresh=fresh&&!sent;
                            if(swap)stageOperationScore(edits,sourceKey,edits.getOrDefault(sourceKey,sourceScore),a,sourceDisplays.get(s),sourceFresh,sourceTracked,packets);
                        }
                        // The native tracked total adds each target's final
                        // value, not every intermediate source operation.
                        total+=value(edits.getOrDefault(targetKey,scores.get(targetKey)));
                    }
                    if(!edits.isEmpty()){edits.forEach(this::putScore);save();}
                    if(!packets.isEmpty())access.broadcast(List.copyOf(packets));
                }else{
                    for(String h:who){
                        var targetKey=new ScoreKey(h,name);
                        for(String s:sources) {
                            var sourceKey=new ScoreKey(s,fromName);
                            var targetScore=scores.getOrDefault(targetKey,newScore(h,name));
                            var sourceScore=scores.getOrDefault(sourceKey,newScore(s,fromName));
                            int a=value(targetScore),b=value(sourceScore);
                            if((op.equals("/=")||op.equals("%="))&&b==0){
                                restoreCommitted();
                                return reply(true,true,"arguments.operation.div0");
                            }
                            int after=operated(op,a,b);
                            if(op.equals("><"))putScore(sourceKey,with(sourceScore,"Score",new IntTag(a)));
                            putScore(targetKey,with(targetScore,"Score",new IntTag(after)));
                        }
                        total+=value(scores.get(targetKey));
                    }
                    publish(previous,access);
                }
                return who.size()==1?reply(feedback,false,"commands.scoreboard.players.operation.success.single",listingObjective(name,obj),scoreFeedbackHolder(target,who.getFirst(),players),number(total)):
                        reply(feedback,false,"commands.scoreboard.players.operation.success.multiple",listingObjective(name,obj),number(who.size()));
            }
            if(!List.of("set","add","remove").contains(verb)||!in.more())return Optional.empty();
            if(READ_ONLY.contains(str(obj,"CriteriaName","dummy")))return reply(true,true,"commands.scoreboard.objectives.modify.readonly",text(name));
            int amount=Integer.parseInt(in.take()),total=0;
            // Native touch/set_value sends a fresh or changed tracked
            // value, including a changed followed display at equal value.
            // Unsupported dynamic holders/team visuals retain old behavior.
            boolean follows=autoUpdate(obj);
            Map<String,Tag> displays=follows?staticAutoDisplays(target,who,name,players):Map.of();
            boolean delta=displays!=null,shownScore=previous.contains(name);
            var edits=delta?new LinkedHashMap<ScoreKey,CompoundTag>():null;
            var packets=delta&&shownScore?new ArrayList<byte[]>():null;
            for(String h:who) {
                var key=new ScoreKey(h,name);
                var score=delta?edits.getOrDefault(key,scores.get(key)):scores.get(key);
                boolean fresh=score==null;
                if(fresh)score=newScore(h,name);
                int before=value(score);
                int after=verb.equals("set")?amount:verb.equals("add")?before+amount:before-amount;
                total+=after;
                if(delta){
                    Tag display=displays.get(h);
                    boolean displayChanged=display!=null&&!display.equals(score.children().get("display"));
                    if(!fresh&&after==before&&!displayChanged)continue;
                    CompoundTag changed;
                    if(fresh)changed=newStaticScore(key,after,true,display,null);
                    else{
                        changed=with(score,"Score",new IntTag(after));
                        if(displayChanged)changed=with(changed,"display",display);
                    }
                    edits.put(key,changed);
                    if(packets!=null)packets.add(new SetScore(h,name,after,Optional.ofNullable(changed.children().get("display")),
                            formatOnWire(changed.children().get("format"))).encode());
                }else putScore(key,with(score,"Score",new IntTag(after)));
            }
            if(delta){
                // Pre-encoded deltas are not visible before the physical
                // owner accepts the complete staged mutation. No score or
                // journal write for a true no-op, and untracked edits are
                // durable without any unrelated objective/slot packets.
                if(!edits.isEmpty()){edits.forEach(this::putScore);save();}
                if(packets!=null&&!packets.isEmpty())access.broadcast(List.copyOf(packets));
            }else publish(previous,access);
            var shown=listingObjective(name,obj);
            if(verb.equals("set")){
                // Native CommandResponseTracker(..., any=false) counts
                // only nonzero result values, even while every selected
                // score really becomes zero and the total returns zero.
                int count=amount==0?0:who.size();
                return count==1?reply(feedback,false,"commands.scoreboard.players.set.success.single",shown,scoreFeedbackHolder(target,who.getFirst(),players),number(amount)):
                        reply(feedback,false,"commands.scoreboard.players.set.success.multiple",shown,number(count),number(amount));
            }
            return who.size()==1?reply(feedback,false,"commands.scoreboard.players."+verb+".success.single",number(amount),shown,scoreFeedbackHolder(target,who.getFirst(),players),number(total)):
                    reply(feedback,false,"commands.scoreboard.players."+verb+".success.multiple",number(amount),shown,number(who.size()));
        } catch(IllegalArgumentException|StockPlayerSelectors.UnsupportedOption invalid){return Optional.empty();}
    }
}
