package calcite.world;

// MIT Calcite plugin/manifest.calx ordinary typed fields. No loader or capability authority.
import calcite.plugin.CalciteV1ManifestDigest.Version;
import calcite.plugin.CalciteV1VersionRequirement;
import calcite.plugin.CalciteV1ResourcePreview;
import java.io.IOException;
import java.util.*;

/** Bounded read-only ordinary manifest family: bare keys or their native
 * quoted spellings, basic/literal strings including native escapes and
 * multiline syntax, decimal i64, bool, flat arrays, dependency tables,
 * directory table, ordinary compatibility/client-mod metadata and port credit table.
 * Other TOML grammar is refused, never heuristically scanned. */
public final class LocalAssetManifest {
    private LocalAssetManifest(){}
    private static final int MAX_BYTES=1048576,MAX_VALUES=8192,MAX_LIST=1024;
    private static final String ID="[a-z][a-z0-9_-]{0,63}";
    private static final Set<String> ROOT_ARRAYS=Set.of("protocol","capabilities","query_services","act_services","service_undo");
    private static final Set<String> DIRECTORY_ARRAYS=Set.of("tags","commands");
    private static final Set<String> PORT_ARRAYS=Set.of("authors","maintainers");
    private static final Set<String> ROW_KEYS=Set.of("mc_version","protocol","calcite_version","players");
    public record Dependency(String id,String requirement,boolean soft){}
    /** Descriptive directory metadata, never a client install/negotiation request. */
    public record ClientMod(String name,String version,String loader,String loaderVersion,Map<String,String> dependencies){
        public ClientMod{dependencies=Collections.unmodifiableMap(new LinkedHashMap<>(dependencies));}
    }
    public record Row(String mcVersion,long protocol,String calciteVersion,Optional<String> players,Optional<ClientMod> clientMod){
        public Row{Objects.requireNonNull(players);Objects.requireNonNull(clientMod);
            if(players.isPresent()&&clientMod.isPresent())throw new IllegalArgumentException("conflicting client metadata");}
        public Row(String mcVersion,long protocol,String calciteVersion,Optional<String> players){
            this(mcVersion,protocol,calciteVersion,players,Optional.empty());
        }
    }
    public record Port(String upstream,String projectPage,List<String> authors,List<String> maintainers,String licenseOrPermission){
        public Port{authors=List.copyOf(authors);maintainers=List.copyOf(maintainers);}
    }
    public record Directory(Optional<String> summary,Optional<String> category,List<String> tags,
                            Optional<String> homepage,Optional<String> source,Optional<String> issues,
                            Optional<String> license,Optional<String> notes,Optional<String> descriptionFile,
                            Optional<String> translationsFile,List<String> commands,Optional<String> trailer,
                            Set<String> pageFiles,List<Row> compatibility,Optional<Port> port) {
        public Directory{tags=List.copyOf(tags);commands=List.copyOf(commands);pageFiles=Set.copyOf(pageFiles);
            compatibility=List.copyOf(compatibility);}
    }
    public record Metadata(String id,String name,String versionText,Version version,long apiMajor,long apiMinor,
            String mcVersion,List<Long> protocols,String main,boolean reloadable,List<String> capabilities,
            Optional<String> dataFolder,List<String> queryServices,List<String> actServices,List<String> serviceUndo,
            List<Dependency> dependencies,Directory directory,Optional<String> directoryReleaseVersion){
        public Metadata{protocols=List.copyOf(protocols);capabilities=List.copyOf(capabilities);
            queryServices=List.copyOf(queryServices);actServices=List.copyOf(actServices);serviceUndo=List.copyOf(serviceUndo);
            dependencies=List.copyOf(dependencies);}
    }
    record Selection(String id,Set<String> pageFiles){
        Selection{pageFiles=Set.copyOf(pageFiles);}
    }
    private static IOException denied(String reason){return new IOException("unsupported local asset manifest "+reason);}
    private static final class Document{
        final Map<String,Object> root=new LinkedHashMap<>(),hard=new LinkedHashMap<>(),soft=new LinkedHashMap<>(),
                page=new LinkedHashMap<>(),port=new LinkedHashMap<>();
        final List<Map<String,Object>> rows=new ArrayList<>();
    }

    /** Bounded TOML subset; the sole nested value family is client display metadata
     * with at most one inline dependency table. No generic recursive parser. */
    private static final class Parser{
        final String text;final Document doc=new Document();final Set<String> tables=new HashSet<>();
        int at,values;String table="";Map<String,Object> fields=doc.root,currentRow,currentPlayers;
        private static final String PLAYERS="directory.compatibility.players", MOD_DEPS=PLAYERS+".dependencies";
        Parser(String text)throws IOException{
            Objects.requireNonNull(text);
            if(text.length()>MAX_BYTES||text.getBytes(java.nio.charset.StandardCharsets.UTF_8).length>MAX_BYTES)throw denied("size");
            if(text.startsWith("\uFEFF"))throw denied("byte order mark");
            for(int i=0;i<text.length();i++){
                char c=text.charAt(i);
                if(Character.isHighSurrogate(c)){
                    if(i+1>=text.length()||!Character.isLowSurrogate(text.charAt(++i)))throw denied("Unicode scalar value");
                }else if(Character.isLowSurrogate(c))throw denied("Unicode scalar value");
                else if(c==0x7f||c<32&&c!='\n'&&c!='\t'&&(c!='\r'||i+1>=text.length()||text.charAt(i+1)!='\n'))
                    throw denied("control character");
            }
            // Native std.toml.parse normalizes CRLF even within multiline strings.
            this.text=text.replace("\r\n","\n");
        }
        boolean end(){return at==text.length();}
        char next(){return end()?'\0':text.charAt(at);}
        boolean take(char c){if(next()!=c||end())return false;at++;return true;}
        void need(char c)throws IOException{if(!take(c))throw denied("declaration at "+at);}
        boolean space(){return next()==' '||next()=='\t';}
        void horizontal(){while(space())at++;}
        void comment(){if(take('#'))while(!end()&&next()!='\r'&&next()!='\n')at++;}
        boolean newline(){return take('\n');}
        void whitespace(){for(;;){horizontal();comment();if(!newline())return;}}
        void lineEnd()throws IOException{horizontal();comment();if(!end()&&!newline())throw denied("trailing declaration at "+at);}
        static boolean word(char c){return c>='a'&&c<='z'||c>='A'&&c<='Z'||c>='0'&&c<='9'||c=='_'||c=='-';}
        String key()throws IOException{return key(false);}
        String key(boolean modName)throws IOException{
            if(next()=='"'||next()=='\''){
                String decoded=string(false);
                // Only quoted spellings of the pre-existing bare key
                // namespace. A quoted dot is not a table separator.
                if(!modName&&(decoded.isEmpty()||!decoded.chars().allMatch(c->word((char)c))))throw denied("quoted key");
                return decoded;
            }
            int start=at;while(word(next()))at++;if(at==start)throw denied("bare key at "+at);return text.substring(start,at);
        }
        private static int hex(char c){
            if(c>='0'&&c<='9')return c-'0';
            if(c>='a'&&c<='f')return c-'a'+10;
            if(c>='A'&&c<='F')return c-'A'+10;
            return -1;
        }
        private void escape(StringBuilder out)throws IOException{
            if(end())throw denied("unterminated escape");
            char c=next();at++;
            switch(c){
                case '"','\\' -> out.append(c);
                case 'n' -> out.append('\n');
                case 't' -> out.append('\t');
                case 'r' -> out.append('\r');
                case 'b' -> out.append('\b');
                case 'f' -> out.append('\f');
                case 'u','U' -> {
                    int n=c=='u'?4:8;long scalar=0;
                    for(int i=0;i<n;i++){
                        int digit=end()?-1:hex(next());if(digit<0)throw denied("Unicode escape");
                        scalar=scalar*16+digit;at++;
                    }
                    if(scalar>0x10ffff||scalar>=0xd800&&scalar<=0xdfff)throw denied("Unicode scalar value");
                    out.appendCodePoint((int)scalar);
                }
                default -> throw denied("escape");
            }
        }
        private boolean triple(char quote){return at+3<=text.length()&&text.charAt(at)==quote
                &&text.charAt(at+1)==quote&&text.charAt(at+2)==quote;}
        String string(boolean multilineAllowed)throws IOException{
            char quote=next();boolean multiline=multilineAllowed&&triple(quote);
            at+=multiline?3:1;
            if(multiline)take('\n');
            var out=new StringBuilder();
            while(!end()){
                char c=next();
                if(c==quote){
                    if(!multiline){at++;return out.toString();}
                    if(triple(quote)){
                        at+=3;
                        // Native allows up to two extra end quotes as text.
                        for(int i=0;i<2&&take(quote);i++)out.append(quote);
                        return out.toString();
                    }
                    at++;out.append(quote);continue;
                }
                if(c=='\\'&&quote=='"'){
                    at++;
                    if(multiline&&(space()||next()=='\n')){
                        horizontal();
                        if(!end()&&next()!='\n')throw denied("multiline escape not at line end");
                        while(space()||next()=='\n')at++;
                    }else escape(out);
                    continue;
                }
                if(c==0x7f||c<' '&&c!='\t'&&(!multiline||c!='\n'))throw denied("string control character");
                out.append(c);at++;
            }
            throw denied("unclosed string");
        }
        Object scalar()throws IOException{
            if(++values>MAX_VALUES)throw denied("value count");
            if(next()=='"'||next()=='\'')return string(true);
            int start=at;
            while(!end()&&!space()&&next()!='\r'&&next()!='\n'&&next()!='#'&&next()!=','&&next()!=']'&&next()!='}')at++;
            String v=text.substring(start,at);
            if(v.equals("true"))return Boolean.TRUE;if(v.equals("false"))return Boolean.FALSE;
            if(!v.matches("[+-]?(0|[1-9][0-9]*)"))throw denied("typed value at "+start);
            try{return Long.parseLong(v);}catch(NumberFormatException ex){throw denied("signed i64 value");}
        }
        Object value()throws IOException{
            if(!take('['))return scalar();
            var list=new ArrayList<Object>();whitespace();if(take(']'))return List.of();
            for(;;){
                if(list.size()>=MAX_LIST)throw denied("array count");
                list.add(scalar());whitespace();if(take(']'))break;need(',');whitespace();if(take(']'))break;
            }
            return List.copyOf(list);
        }
        // The only inline table family admitted is the descriptive players
        // table and its single optional dependency table. No dotted keys,
        // arbitrary recursion or authority-bearing tables are introduced.
        Map<String,Object> clientTable(boolean dependencies)throws IOException{
            if(++values>MAX_VALUES)throw denied("value count");
            need('{');horizontal();var result=new LinkedHashMap<String,Object>();
            if(take('}'))return result;
            for(;;){
                if(result.size()>=MAX_LIST)throw denied("client metadata table count");
                String name=key(dependencies);horizontal();need('=');horizontal();
                Object v=!dependencies&&name.equals("dependencies")&&next()=='{'?clientTable(true):value();
                if(result.putIfAbsent(name,v)!=null)throw denied("duplicate client metadata key "+name);
                horizontal();if(take('}'))return result;need(',');horizontal();
            }
        }
        void table()throws IOException{
            need('[');boolean array=take('[');horizontal();
            String name=key();int parts=1;horizontal();
            while(take('.')){if(++parts>4)throw denied("table depth");horizontal();name+="."+key();horizontal();}
            need(']');if(array)need(']');
            lineEnd();
            if(array){
                if(!name.equals("directory.compatibility")||!tables.contains("directory")||doc.page.containsKey("compatibility"))
                    throw denied("array table "+name);
                if(doc.rows.size()>=MAX_LIST)throw denied("compatibility row count");
                fields=new LinkedHashMap<>();currentRow=fields;currentPlayers=null;doc.rows.add(fields);table=name;return;
            }
            if(name.equals(PLAYERS)){
                if(currentRow==null||currentRow.containsKey("players"))throw denied("client metadata row/table collision");
                fields=new LinkedHashMap<>();currentPlayers=fields;currentRow.put("players",fields);table=name;return;
            }
            if(name.equals(MOD_DEPS)){
                if(currentPlayers==null||currentPlayers.containsKey("dependencies"))throw denied("client metadata dependency table collision");
                fields=new LinkedHashMap<>();currentPlayers.put("dependencies",fields);table=name;return;
            }
            if(!Set.of("dependencies","soft-dependencies","directory","directory.port").contains(name)||
                    !tables.add(name))throw denied("table "+name);
            String rootKey=name.equals("directory.port")?"directory":name;
            if(doc.root.containsKey(rootKey))throw denied("table collides with root key");
            if(name.equals("directory.port")&&(!tables.contains("directory")||doc.page.containsKey("port")))
                throw denied("directory port table");
            table=name;fields=switch(name){
                case "dependencies"->doc.hard;case "soft-dependencies"->doc.soft;
                case "directory"->doc.page;case "directory.port"->doc.port;default->throw new AssertionError();
            };
        }
        Document parse()throws IOException{
            while(true){
                whitespace();if(end())return doc;
                if(next()=='['){table();continue;}
                String name=key(table.equals(MOD_DEPS));horizontal();need('=');horizontal();
                Object v=next()=='{'&&(table.equals("directory.compatibility")&&name.equals("players")||table.equals(PLAYERS)&&name.equals("dependencies"))
                        ?clientTable(table.equals(PLAYERS)):value();lineEnd();
                // Unknown text declarations were admitted by the original literal family;
                // unfamiliar typed declarations and alternate table semantics remain refused.
                boolean typed=switch(table){
                    case ""->ROOT_ARRAYS.contains(name)||name.equals("reloadable");
                    case "directory"->DIRECTORY_ARRAYS.contains(name);
                    case "directory.port"->PORT_ARRAYS.contains(name);
                    case "directory.compatibility"->name.equals("protocol")||name.equals("players");
                    case PLAYERS,MOD_DEPS->true; // typed values are diagnosed by the listing reader only
                    default->false;
                };
                if(!(v instanceof String)&&!typed)throw denied("typed declaration "+name);
                if(table.equals("directory.compatibility")&&!ROW_KEYS.contains(name))throw denied("compatibility key "+name);
                if((table.equals(PLAYERS)||table.equals(MOD_DEPS))&&fields.size()>=MAX_LIST)throw denied("client metadata table count");
                if(fields.putIfAbsent(name,v)!=null)throw new IOException("duplicate local asset manifest key: "+name);
            }
        }
    }

    public static void requireLiteralIdentity(String text,String expected)throws IOException{parse(text,expected);}
    static Selection parse(String text,String expected)throws IOException{
        var metadata=inspect(text);
        if(!metadata.id.equals(expected))throw new IOException("local asset manifest requires matching literal id, version and api_version");
        return new Selection(expected,metadata.directory.pageFiles);
    }

    public static Metadata inspect(String text)throws IOException{
        try{return inspect(new Parser(text).parse());}
        catch(IllegalArgumentException invalid){throw new IOException("local asset manifest: "+invalid.getMessage(),invalid);}
    }
    record DirectoryCheck(Metadata metadata,List<String> problems){}
    /** Same admitted typed family, but only the explicit directory metadata
     * inspector asks for native listing diagnostics. Asset selection and
     * local bundle packaging do not depend on directory eligibility. */
    static DirectoryCheck inspectDirectory(String text)throws IOException{
        try{
            var parser=new Parser(text);var doc=parser.parse();var metadata=inspect(doc,true);
            return new DirectoryCheck(metadata,LocalDirectoryListingRules.check(metadata,
                    parser.tables.contains("directory"),doc.root.containsKey("directory"),
                    doc.page.keySet(),parser.tables.contains("directory.port"),doc.port.keySet(),doc.rows));
        }catch(IllegalArgumentException invalid){throw new IOException("local asset manifest: "+invalid.getMessage(),invalid);}
    }

    private static String required(Map<String,Object> fields,String key)throws IOException{
        if(!(fields.get(key) instanceof String s))throw denied("required text "+key);return s;
    }
    private static Optional<String> optional(Map<String,Object> fields,String key)throws IOException{
        return fields.containsKey(key)?Optional.of(required(fields,key)):Optional.empty();
    }
    private static List<String> strings(Map<String,Object> fields,String key,boolean unique)throws IOException{
        if(!fields.containsKey(key))return List.of();
        if(!(fields.get(key) instanceof List<?> list))throw denied("string array "+key);
        var out=new ArrayList<String>();for(Object v:list){if(!(v instanceof String s))throw denied("string array "+key);out.add(s);}
        return unique?List.copyOf(new LinkedHashSet<>(out)):List.copyOf(out);
    }
    private static List<Long> protocols(Map<String,Object> root)throws IOException{
        Object value=root.get("protocol");if(value==null)return List.of();if(value instanceof Long n)return List.of(n);
        if(!(value instanceof List<?> list))throw denied("protocol integer or array");
        var out=new ArrayList<Long>();for(Object v:list){if(!(v instanceof Long n))throw denied("protocol integer or array");out.add(n);}return out;
    }
    private static long[] api(String raw)throws IOException{
        String[] parts=raw.strip().split("\\.",-1);
        if(parts.length<1||parts.length>2)throw denied("api_version");
        long[] out={0,0};
        for(int i=0;i<parts.length;i++){
            if(!parts[i].matches("[0-9]+"))throw denied("api_version");
            try{out[i]=Long.parseLong(parts[i]);}catch(NumberFormatException ex){throw denied("api_version");}
            if(out[i]>0xffff_ffffL)throw denied("api_version");
        }
        return out;
    }
    private static boolean id(String text){return text.matches(ID);}
    private static boolean reserved(String id){return id.equals("minecraft")||id.equals("calcite");}
    private static void dataFolder(String folder)throws IOException{
        String lower=folder.toLowerCase(Locale.ROOT);
        if(!folder.matches("[a-zA-Z0-9_.-]{1,64}")||CalciteV1ResourcePreview.nameFault(folder).isPresent()||lower.equals("sdk"))
            throw denied("data_folder name");
        for(String suffix:List.of(".toml",".calcite",".wasm",".so",".dylib",".dll",".lib",".h",".part"))
            if(lower.endsWith(suffix))throw denied("data_folder reserved name");
    }
    private static Optional<String> releaseVersion(String version){
        // Native directory review is stricter than native Manifest.Version.parse.
        if(version.length()>128||!version.matches("[0-9]+\\.[0-9]+\\.[0-9]+(?:-[0-9A-Za-z.-]+)?(?:\\+[0-9A-Za-z.-]+)?"))return Optional.empty();
        try{Version.parse(version);int plus=version.indexOf('+');return Optional.of(plus<0?version:version.substring(0,plus));}
        catch(IllegalArgumentException invalid){return Optional.empty();}
    }
    private static Optional<ClientMod> clientMod(Object raw){
        if(!(raw instanceof Map<?,?> mod)||!(mod.get("mod") instanceof String name)
                ||!(mod.get("mod_version") instanceof String version)||!(mod.get("loader") instanceof String loader)
                ||!(mod.get("loader_version") instanceof String loaderVersion))return Optional.empty();
        var dependencies=new LinkedHashMap<String,String>();
        if(mod.containsKey("dependencies")){
            if(!(mod.get("dependencies") instanceof Map<?,?> given))return Optional.empty();
            for(var entry:given.entrySet()){
                if(!(entry.getKey() instanceof String key)||!(entry.getValue() instanceof String value))return Optional.empty();
                dependencies.put(key,value);
            }
        }
        return Optional.of(new ClientMod(name,version,loader,loaderVersion,dependencies));
    }
    private static Metadata inspect(Document doc)throws IOException{return inspect(doc,false);}
    private static Metadata inspect(Document doc,boolean directoryDiagnostics)throws IOException{
        var root=doc.root;String id=required(root,"id"),versionText=required(root,"version"),apiText=required(root,"api_version");
        if(!id(id)||reserved(id)||versionText.isBlank()||apiText.isBlank())
            throw new IOException("local asset manifest requires matching literal id, version and api_version");
        var version=Version.parse(versionText);var api=api(apiText);String name=optional(root,"name").orElse(id);
        String mc=optional(root,"mc_version").orElse("");var protocols=protocols(root);
        String main=optional(root,"main").orElse("");if(root.containsKey("main")&&CalciteV1ResourcePreview.mainFault(main).isPresent())throw denied("relative main file");
        boolean reloadable=true;if(root.containsKey("reloadable")){
            if(!(root.get("reloadable") instanceof Boolean b))throw denied("reloadable bool");reloadable=b;
        }
        var caps=strings(root,"capabilities",true);var folder=optional(root,"data_folder");
        if(folder.isPresent())dataFolder(folder.orElseThrow());
        if(caps.contains("data_folder")!=folder.isPresent())throw denied("data_folder and capability must be paired");
        var dependencies=new ArrayList<Dependency>();var named=new HashSet<String>();
        for(var table:List.of(doc.hard,doc.soft))for(var e:table.entrySet()){
            String dep=e.getKey();if(!id(dep)||dep.equals(id)||!named.add(dep))throw denied("dependency id/self/duplicate");
            if(!(e.getValue() instanceof String value))throw denied("dependency requirement text");
            dependencies.add(new Dependency(dep,CalciteV1VersionRequirement.parse(value).text(),table==doc.soft));
        }
        var page=new LinkedHashSet<String>();
        for(String key:List.of("description_file","translations_file")){
            String path=optional(doc.page,key).orElse(null);if(path==null)continue;
            String suffix=key.equals("description_file")?".md":".json";
            if(!path.startsWith("assets/")||!path.endsWith(suffix)||CalciteV1ResourcePreview.nameFault(path).isPresent())
                throw new IOException("local asset directory page must have a portable assets/ "+suffix+" name");
            page.add(path); // name matching only; never open a manifest-selected path
        }
        var rows=new ArrayList<Row>();
        for(var row:doc.rows){
            String rowMc=required(row,"mc_version"),calcite=required(row,"calcite_version");
            if(!(row.get("protocol") instanceof Long proto)||proto<0||proto>Integer.MAX_VALUE)throw denied("directory compatibility protocol");
            Object raw=row.get("players");var players=raw instanceof String plain?Optional.of(plain):Optional.<String>empty();
            var mod=clientMod(raw);
            // Client-mod schema expansion is only for the explicit
            // read-only listing inspector. Keep the prior selected-asset,
            // detached data-pack and non-first-ID packing family unchanged.
            if(!directoryDiagnostics&&raw!=null&&players.filter("no_client_install"::equals).isEmpty())
                throw denied("directory player metadata family");
            rows.add(new Row(rowMc,proto,calcite,players,mod));
        }
        Optional<Port> port=doc.port.isEmpty()?Optional.empty():Optional.of(new Port(required(doc.port,"upstream"),
                required(doc.port,"project_page"),strings(doc.port,"authors",false),strings(doc.port,"maintainers",false),
                required(doc.port,"license_or_permission")));
        var directory=new Directory(optional(doc.page,"summary"),optional(doc.page,"category"),strings(doc.page,"tags",false),
                optional(doc.page,"homepage"),optional(doc.page,"source"),optional(doc.page,"issues"),optional(doc.page,"license"),
                optional(doc.page,"notes"),optional(doc.page,"description_file"),optional(doc.page,"translations_file"),
                strings(doc.page,"commands",false),optional(doc.page,"trailer"),page,rows,port);
        return new Metadata(id,name,versionText,version,api[0],api[1],mc,protocols,main,reloadable,caps,folder,
                strings(root,"query_services",true),strings(root,"act_services",true),strings(root,"service_undo",true),dependencies,directory,releaseVersion(versionText));
    }
}
