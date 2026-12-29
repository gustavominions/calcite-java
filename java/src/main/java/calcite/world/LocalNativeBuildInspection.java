package calcite.world;

// MIT Calcite plugin/directory_inspect.calx format_problem/native_check and
// Calx std.plugin.file read_head. Read-only; a descriptor is a self claim,
// never a code-safety result, trust grant, nor permission to load native code.
import java.util.List;
import java.util.Locale;
import java.util.ArrayList;
import java.util.Optional;
import java.util.Set;

public final class LocalNativeBuildInspection {
    private LocalNativeBuildInspection(){}
    static final Set<String> KEYS=Set.of("linux-x64","linux-arm64","windows-x64","windows-arm64","macos-x64","macos-arm64");
    static final String TRUSTED="Trusted Native",SELF_CLAIM="Safe Native Calx";
    // Native file-reader signature in its original masked spelling. Unmasked
    // only in the private reader; no output, writer, proposal or patch of code.
    private static final byte[] SIGNATURE=signature();
    private static final int[] PREFIX=prefix();
    private static byte[] signature(){
        int[] masked={0xd3,0x19,0x1b,0x16,0x02,0x77,0x0a,0x16,0x0f,0x1d,0x13,0x14,0x57,0x50,0x40,0x50};
        byte[] bytes=new byte[masked.length];for(int i=0;i<bytes.length;i++)bytes[i]=(byte)(masked[i]^0x5a);return bytes;
    }
    private static int[] prefix(){
        int[] out=new int[SIGNATURE.length];for(int i=1,k=0;i<out.length;i++){
            while(k>0&&SIGNATURE[k]!=SIGNATURE[i])k=out[k-1];if(SIGNATURE[k]==SIGNATURE[i])k++;out[i]=k;
        }return out;
    }
    public record Claim(long abiVersion,long structSize,boolean trustedRequired,boolean fuel){}
    public record Report(String key,String entry,String reportedBadge,Optional<Claim> claim,List<String> problems,Optional<String> note){
        public Report{problems=List.copyOf(problems);}
    }
    static Optional<String> key(String name){
        if(!name.startsWith("native/"))return Optional.empty();
        int dot=name.lastIndexOf('.');if(dot<7)return Optional.empty();
        String key=name.substring(7,dot);if(!KEYS.contains(key))return Optional.empty();
        String suffix=key.startsWith("windows-")?".dll":key.startsWith("macos-")?".dylib":".so";
        return name.equals("native/"+key+suffix)?Optional.of(key):Optional.empty();
    }
    private static int u(byte b){return Byte.toUnsignedInt(b);}
    private static int le16(byte[] b,int at){return u(b[at])|(u(b[at+1])<<8);}
    private static long le32(byte[] b,int at){return Integer.toUnsignedLong(le16(b,at)|(le16(b,at+2)<<16));}

    /** Streaming one verified inflated extent, keeping at most the fixed format and descriptor windows. */
    static final class Reader{
        final String key,entry;
        final byte[] beginning=new byte[64],pe=new byte[26],tail=new byte[16];
        long count,peAt=-1,first=-1,second=-1;
        int matched;
        Reader(String key,String entry){this.key=key;this.entry=entry;}
        void bytes(byte[] bytes,int offset,int length){
            long end=count+length;
            if(count<beginning.length){
                int n=(int)Math.min(length,beginning.length-count);
                System.arraycopy(bytes,offset,beginning,(int)count,n);
            }
            if(key.startsWith("windows-")){
                if(peAt<0&&end>=64){
                    peAt=le32(beginning,60);
                    if(peAt<64)System.arraycopy(beginning,(int)peAt,pe,0,(int)Math.min(pe.length,64-peAt));
                }
                if(peAt>=0){
                    long from=Math.max(count,peAt),to=Math.min(end,peAt+pe.length);
                    if(to>from)System.arraycopy(bytes,offset+(int)(from-count),pe,(int)(from-peAt),(int)(to-from));
                }
            }
            if(second<0){
                int endIndex=offset+length;
                for(int i=offset;i<endIndex;i++){
                    byte value=bytes[i];long at=count+i-offset;
                    if(first>=0&&at>=first+SIGNATURE.length&&at<first+32)tail[(int)(at-first-SIGNATURE.length)]=value;
                    while(matched>0&&SIGNATURE[matched]!=value)matched=PREFIX[matched-1];
                    if(SIGNATURE[matched]==value){
                        if(++matched==SIGNATURE.length){
                            long start=at-SIGNATURE.length+1;matched=PREFIX[matched-1];
                            if(first<0)first=start;
                            else{second=start;break;}
                        }
                    }
                }
            }
            count=end;
        }
        private String formatProblem(){
            boolean arm=key.endsWith("-arm64");
            if(key.startsWith("linux-")){
                if(count<64||u(beginning[0])!=0x7f||beginning[1]!='E'||beginning[2]!='L'||beginning[3]!='F')return "isn't an ELF file";
                if(beginning[4]!=2||beginning[5]!=1)return "isn't a 64-bit little-endian ELF file";
                if(le16(beginning,16)!=3)return "isn't an ELF shared object";
                int machine=le16(beginning,18),want=arm?183:62;
                if(machine!=want)return "is an ELF file for machine "+machine+", and "+key+" is machine "+want;
                return null;
            }
            if(key.startsWith("windows-")){
                if(count<64||beginning[0]!='M'||beginning[1]!='Z'||peAt>count-pe.length||le32(pe,0)!=0x4550)
                    return "isn't a PE file";
                int machine=le16(pe,4),want=arm?0xaa64:0x8664;
                if(machine!=want)return String.format(Locale.ROOT,"is a PE file for machine 0x%04x, and %s is machine 0x%04x",machine,key,want);
                if((le16(pe,22)&0x2000)==0)return "isn't a DLL";
                if(le16(pe,24)!=0x20b)return "isn't a PE32+ file";
                return null;
            }
            if(key.startsWith("macos-")){
                if(count<32||le32(beginning,0)!=0xfeedfacfL)return "isn't a 64-bit little-endian Mach-O file";
                long cpu=le32(beginning,4),want=arm?0x0100000cL:0x01000007L;
                if(cpu!=want)return String.format(Locale.ROOT,"is a Mach-O file for CPU type 0x%08x, and %s is 0x%08x",cpu,key,want);
                long kind=le32(beginning,12);if(kind!=6&&kind!=8)return "is a Mach-O file of type "+kind+", not a dynamic library or bundle";
                return null;
            }
            throw new IllegalStateException("unlisted native build target");
        }
        Report finish(){
            var problems=new ArrayList<String>();String bad=formatProblem();if(bad!=null)problems.add(entry+": "+bad);
            String note=null;Claim claim=null;
            if(second>=0)note="the plugin descriptor head is there twice, at "+first+" and "+second;
            else if(first>=0){
                long rest=count-first;
                if(rest<20)note="the plugin descriptor head at "+first+" is cut short";
                else if(le32(tail,0)!=1)note="unknown plugin descriptor head layout "+le32(tail,0);
                else if(rest<32)note="the plugin descriptor head at "+first+" is cut short";
                else if(u(tail[12])>1||u(tail[13])>1)note="the plugin descriptor head at "+first+" has a flag that isn't 0 or 1";
                else{
                    claim=new Claim(le32(tail,4),le32(tail,8),tail[12]==1,tail[13]==1);
                    if(claim.abiVersion!=1)problems.add(entry+": its descriptor head says ABI version "+claim.abiVersion+", and Calcite reads version 1");
                    else if(claim.structSize<48)problems.add(entry+": its descriptor head says the descriptor is "+claim.structSize+" bytes, under the 48 Calcite reads");
                }
            }
            String badge=claim!=null&&problems.isEmpty()&&!claim.trustedRequired&&claim.fuel?SELF_CLAIM:TRUSTED;
            return new Report(key,entry,badge,Optional.ofNullable(claim),problems,Optional.ofNullable(note==null?null:entry+": "+note+", so it's "+TRUSTED));
        }
    }
}
