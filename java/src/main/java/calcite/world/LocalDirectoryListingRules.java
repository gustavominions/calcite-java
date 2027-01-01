package calcite.world;

// Native plugin/directory_listing.calx listing_of/read_listing, bounded
// existing typed metadata family only. No new parser/loader authority.
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;

final class LocalDirectoryListingRules {
    private LocalDirectoryListingRules(){}
    private static final String AT="plugin.toml: directory";
    private static final List<String> KEYS=List.of("summary","category","tags","homepage","source","issues","license","notes","description_file","translations_file","commands","trailer","compatibility","port"),
        PORT=List.of("upstream","project_page","authors","maintainers","license_or_permission"),
        MOD=List.of("mod","mod_version","loader","loader_version","dependencies"),
        CATEGORIES=List.of("admin","chat","economy","gameplay","library","minigames","protection","utility","world","other");
    private static final String NO_CLIENT="no_client_install";
    private static String shown(String value){
        // Same bounded displayed prefix as native escaped(clipped(value)).
        var out=new StringBuilder();int bytes=0;
        for(int i=0;i<value.length();){
            int c=value.codePointAt(i);i+=Character.charCount(c);
            String single=LocalDirectoryPageContent.escaped(new String(Character.toChars(c)));
            int n=single.getBytes(StandardCharsets.UTF_8).length;
            if(bytes+n>128){out.append('…');break;}
            out.append(single);bytes+=n;
        }
        return out.toString();
    }
    private static boolean text(Optional<String> value,String at,List<String> problems){
        if(value.isEmpty()){problems.add(at+": it's missing");return false;}
        return text(value.orElseThrow(),at,problems);
    }
    private static boolean text(String value,String at,List<String> problems){
        try{LocalDirectoryPageContent.shortText(value);return true;}
        catch(IOException invalid){problems.add(at+": "+invalid.getMessage());return false;}
    }
    private static void keys(Set<String> actual,List<String> known,String at,List<String> problems){
        for(String key:actual)if(!known.contains(key)){
            if(key.equals("status")&&at.endsWith(".port"))
                problems.add(at+".status: only the directory's review confirms a port official, so plugin.toml doesn't give a status");
            else problems.add(at+": `"+shown(key)+"` isn't one of its keys: "+String.join(", ",known));
        }
    }
    private static boolean asciiAlnum(char c){return c>='a'&&c<='z'||c>='A'&&c<='Z'||c>='0'&&c<='9';}
    private static boolean hex(char c){return c>='0'&&c<='9'||c>='a'&&c<='f'||c>='A'&&c<='F';}
    private static String linkProblem(String value,boolean page){
        if(value.getBytes(StandardCharsets.UTF_8).length>256)return "it's over 256 bytes";
        if(!value.startsWith("https://"))return "it doesn't start with https://";
        int i=8,labels=0,label=0;
        for(;i<value.length()&&value.charAt(i)!='/';i++){
            char c=value.charAt(i);
            if(c=='.'){
                if(label==0)return "its host has an empty part";
                labels++;label=0;
            }else if(asciiAlnum(c)||c=='-')label++;
            else return "its host has only letters, digits, `-` and `.`, with no port, user, query or fragment";
        }
        if(label==0)return "its host has an empty part";
        if(labels==0)return "its host isn't a domain name";
        boolean path=i<value.length();
        for(;i<value.length();i++){
            char c=value.charAt(i);
            if(c=='%'){
                if(i+2>=value.length()||!hex(value.charAt(i+1))||!hex(value.charAt(i+2)))
                    return "its path has a `%` that isn't before two hex digits";
                i+=2;continue;
            }
            if(c=='?'||c=='#')return "it has a query or a fragment";
            if(!asciiAlnum(c)&&"-._~!$&'()*+,;=:@/".indexOf(c)<0)return "its path has a character a link doesn't";
        }
        if(page){
            String lower=value.toLowerCase(Locale.ROOT);
            if(lower.endsWith(".jar")||lower.endsWith(".zip"))return "it's a download, and a project page isn't";
            if(!path)return "it has no path, and a project page does";
        }
        return null;
    }
    private static boolean link(Optional<String> value,String at,boolean page,List<String> problems){
        if(value.isEmpty())return true;
        String s=value.orElseThrow(),why=linkProblem(s,page);
        if(why==null)return true;
        problems.add(at+": `"+shown(s)+"` isn't a link a listing gives: "+why);return false;
    }

    private static boolean id(String s){
        boolean alnum=false;
        for(int i=0;i<s.length();i++){
            char c=s.charAt(i);
            if(asciiAlnum(c))alnum=true;else if(c!='.'&&c!='-')return false;
        }
        return alnum;
    }
    private static boolean ref(String s,String prefix){return s.startsWith(prefix)&&id(s.substring(prefix.length()));}
    private static boolean licenseId(String s){
        int colon=s.indexOf(':');
        if(colon>=0)return ref(s.substring(0,colon),"DocumentRef-")&&ref(s.substring(colon+1),"LicenseRef-");
        if(s.startsWith("LicenseRef-"))return ref(s,"LicenseRef-");
        return id(s.endsWith("+")?s.substring(0,s.length()-1):s);
    }
    private static String licenseProblem(String value){
        if(value.getBytes(StandardCharsets.UTF_8).length>256)return "it's over 256 bytes";
        for(int i=0;i<value.length();i++)
            if(!asciiAlnum(value.charAt(i))&&".-+:() ".indexOf(value.charAt(i))<0)
                return "it has a character other than ASCII letters, digits, `.`, `-`, `+`, `:`, parentheses and spaces";
        var tokens=new ArrayList<String>();int start=0;
        for(int i=0;i<value.length();i++){
            char c=value.charAt(i);
            if(c==' '||c=='('||c==')'){
                if(i>start)tokens.add(value.substring(start,i));
                if(c!=' ')tokens.add(Character.toString(c));start=i+1;
            }
        }
        if(value.length()>start)tokens.add(value.substring(start));
        if(tokens.isEmpty())return "it's blank";
        boolean after=false,licensed=false,exception=false;int depth=0;
        for(String token:tokens){
            if(exception){
                if(token.equals("AND")||token.equals("OR")||token.equals("WITH")||!id(token))
                    return "`"+token+"` after WITH isn't an exception ID";
                exception=false;after=true;licensed=false;
            }else if(token.equals("(")){
                if(after)return "it has a `(` where AND or OR goes";
                depth++;
            }else if(token.equals(")")){
                if(!after)return "it has a `)` where a license goes";
                if(depth==0)return "it has a `)` with no `(` before it";
                depth--;licensed=false;
            }else if(token.equals("AND")||token.equals("OR")){
                if(!after)return "it has "+token+" where a license goes";
                after=false;licensed=false;
            }else if(token.equals("WITH")){
                if(!licensed)return "it has WITH where it doesn't follow a license";
                exception=true;
            }else{
                if(after)return "it has `"+token+"` where AND, OR or WITH goes, which are in capitals";
                if(!licenseId(token))return "`"+token+"` isn't a license ID, a LicenseRef- ID or a DocumentRef-…:LicenseRef-… ID";
                after=true;licensed=true;
            }
        }
        if(exception||!after)return "it ends where a license goes";
        if(depth>0)return "it has a `(` with no `)` after it";
        return null;
    }
    private static void tags(List<String> tags,List<String> problems){
        if(tags.size()>5){problems.add(AT+".tags: it has "+tags.size()+", and a listing has at most 5");return;}
        var seen=new HashSet<String>();
        for(int i=0;i<tags.size();i++){
            String s=tags.get(i),at=AT+".tags["+i+"]";
            if(!s.matches("[a-z0-9-]{1,24}"))problems.add(at+": `"+shown(s)+"` isn't a tag, which is 1 to 24 of a to z, 0 to 9 and -");
            else if(!seen.add(s))problems.add(at+": `"+s+"` is there twice");
        }
    }
    private static void commands(List<String> commands,List<String> problems){
        if(commands.size()>16){problems.add(AT+".commands: it has "+commands.size()+", and a listing has at most 16");return;}
        var seen=new HashSet<String>();
        for(int i=0;i<commands.size();i++){
            String s=commands.get(i),at=AT+".commands["+i+"]",why=null;
            try{LocalDirectoryPageContent.shortText(s);}
            catch(IOException error){why=error.getMessage();}
            if(why==null&&s.codePointCount(0,s.length())>128)why="it's over 128 characters";
            if(why==null&&(!s.startsWith("/")||s.startsWith("/ ")))why="it doesn't start with / and the command's name";
            if(why!=null)problems.add(at+": `"+shown(s)+"` isn't a command a listing shows: "+why);
            else if(!seen.add(s))problems.add(at+": `"+s+"` is there twice");
        }
    }
    private static void credits(List<String> credits,Set<String> keys,String field,List<String> problems){
        String at=AT+".port."+field;
        if(!keys.contains(field)){problems.add(at+": it's missing");return;}
        if(credits.isEmpty())problems.add(at+": it's empty");
        var seen=new HashSet<String>();
        for(int i=0;i<credits.size();i++){
            String s=credits.get(i),member=at+"["+i+"]";
            if(text(s,member,problems)&&!seen.add(s))problems.add(member+": `"+s+"` is there twice");
        }
    }
    private static String kind(Object value){
        if(value instanceof String)return "a string";if(value instanceof Long)return "an integer";
        if(value instanceof Boolean)return "a bool";if(value instanceof List<?>)return "an array";
        return "a table";
    }
    private static boolean checkedText(Object value,String at,List<String> problems){
        if(value==null){problems.add(at+": it's missing");return false;}
        if(!(value instanceof String s)){problems.add(at+": it's "+kind(value)+", not text");return false;}
        return text(s,at,problems);
    }
    private static boolean clientMod(Object value,String at,List<String> problems){
        if(!(value instanceof Map<?,?> mod)){problems.add(at+": it's "+kind(value)+", not a table");return false;}
        var names=new LinkedHashSet<String>();for(var key:mod.keySet())names.add((String)key);
        keys(names,MOD,at,problems);
        boolean valid=true;
        for(var field:List.of("mod","mod_version","loader","loader_version"))
            if(!checkedText(mod.get(field),at+"."+field,problems))valid=false;
        if(mod.containsKey("dependencies")){
            Object dependencies=mod.get("dependencies");String here=at+".dependencies";
            if(!(dependencies instanceof Map<?,?> deps)){
                problems.add(here+": it's "+kind(dependencies)+", not a table of mods and versions");valid=false;
            }else for(var entry:deps.entrySet()){
                String name=(String)entry.getKey();
                try{LocalDirectoryPageContent.shortText(name);}
                catch(IOException invalid){problems.add(here+": a mod's name: "+invalid.getMessage());valid=false;continue;}
                if(!checkedText(entry.getValue(),here+"."+name,problems))valid=false;
            }
        }
        return valid;
    }
    static List<String> check(LocalAssetManifest.Metadata manifest,boolean directory,boolean nonTable,
            Set<String> pageKeys,boolean portTable,Set<String> portKeys,List<Map<String,Object>> rawRows){
        var problems=new ArrayList<String>();
        text(manifest.name(),"plugin.toml: name",problems);
        for(var dep:manifest.dependencies())if(!dep.soft())
            text(dep.requirement(),"plugin.toml: [dependencies] "+dep.id(),problems);
        int beforeListing=problems.size();
        if(!directory){
            problems.add(nonTable?AT+": it's a string, not a table":
                    "plugin.toml: there's no [directory] table, which a directory release needs");
            return List.copyOf(problems);
        }
        keys(pageKeys,KEYS,AT,problems);
        var d=manifest.directory();
        text(d.summary(),AT+".summary",problems);
        if(d.category().isEmpty())problems.add(AT+".category: it's missing, and it's one of "+String.join(", ",CATEGORIES));
        else if(!CATEGORIES.contains(d.category().orElseThrow()))problems.add(AT+".category: `"+shown(d.category().orElseThrow())+"` isn't a category, which is one of "+String.join(", ",CATEGORIES));
        tags(d.tags(),problems);
        link(d.homepage(),AT+".homepage",false,problems);link(d.source(),AT+".source",false,problems);link(d.issues(),AT+".issues",false,problems);
        d.license().ifPresent(license->{
            String why=licenseProblem(license);
            if(why!=null)problems.add(AT+".license: `"+shown(license)+"` isn't an SPDX license expression, such as MIT or Apache-2.0 OR MIT: "+why);
        });
        d.notes().ifPresent(notes->{
            try{LocalDirectoryPageContent.longText(notes,2000);}
            catch(IOException invalid){problems.add(AT+".notes: "+invalid.getMessage());}
        });
        // Description and translations names already passed the existing
        // canonical path and suffix gate before this read-only listing check.
        commands(d.commands(),problems);link(d.trailer(),AT+".trailer",true,problems);
        boolean port=false;
        if(portTable){
            keys(portKeys,PORT,AT+".port",problems);
            if(d.port().isPresent()){
                var p=d.port().orElseThrow();
                boolean upstream=text(p.upstream(),AT+".port.upstream",problems);
                boolean page=link(Optional.of(p.projectPage()),AT+".port.project_page",true,problems);
                credits(p.authors(),portKeys,"authors",problems);credits(p.maintainers(),portKeys,"maintainers",problems);
                boolean license=text(p.licenseOrPermission(),AT+".port.license_or_permission",problems);
                port=upstream&&page&&license;
            }else for(String key:PORT)problems.add(AT+".port."+key+": it's missing");
        }else if(pageKeys.contains("port"))problems.add(AT+".port: it's a string, not a table");
        var rows=d.compatibility();var seen=new ArrayList<List<Object>>();
        if(rows.isEmpty())problems.add(AT+".compatibility: "+(pageKeys.contains("compatibility")?
                "it's a string, not a list of [[directory.compatibility]] rows":
                "it's missing, and a [[directory.compatibility]] row gives each Minecraft version and protocol the release supports"));
        for(int i=0;i<rows.size();i++){
            var row=rows.get(i);String at=AT+".compatibility["+i+"]";
            boolean mc=text(row.mcVersion(),at+".mc_version",problems);
            boolean calcite=text(row.calciteVersion(),at+".calcite_version",problems);
            Object raw=rawRows.get(i).get("players");boolean told=true;Object client=NO_CLIENT;
            if(raw instanceof String label){
                if(!label.equals(NO_CLIENT)){problems.add(at+".players: `"+shown(label)+"` isn't "+NO_CLIENT+" or a table naming the mod");told=false;}
            }else if(raw!=null){
                told=clientMod(raw,at+".players",problems);
                if(told)client=row.clientMod().orElseThrow();
            }else if(port){
                problems.add(at+".players: it's missing, and a port says what players install: "+NO_CLIENT+" or a table naming the mod");told=false;
            }
            if(!mc||!calcite||!told)continue;
            var key=List.<Object>of(row.mcVersion(),row.protocol(),row.calciteVersion(),client);
            int prior=seen.indexOf(key);
            if(prior>=0)problems.add(at+": it's the same as row "+prior);else seen.add(key);
        }
        if(problems.size()==beforeListing)for(int i=0;i<rows.size();i++){
            var row=rows.get(i);String at=AT+".compatibility["+i+"]";
            if(!manifest.mcVersion().isEmpty()&&!row.mcVersion().equals(manifest.mcVersion()))
                problems.add(at+".mc_version: `"+shown(row.mcVersion())+"` isn't `"+shown(manifest.mcVersion())+"`, the Minecraft version plugin.toml is pinned to");
            if(!manifest.protocols().isEmpty()&&!manifest.protocols().contains(row.protocol()))
                problems.add(at+".protocol: "+row.protocol()+" isn't among the protocols plugin.toml is pinned to");
        }
        return List.copyOf(problems);
    }
}
