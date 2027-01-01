package com.ppt.k90monitor;

import android.os.SystemClock;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.Pattern;

/** Read-only Linux CPUFreq/thermal diagnostics. No sysfs writes or governor changes. */
final class CpuDiagnostics {
    static final String CPU="/sys/devices/system/cpu", TH="/sys/class/thermal";
    static final String[] FIELDS={"scaling_cur_freq","cpuinfo_cur_freq","cpuinfo_max_freq","scaling_max_freq","scaling_min_freq","scaling_governor","related_cpus","affected_cpus"};
    static final long NA=-1;
    static String read(String path) {
        try (BufferedReader r=new BufferedReader(new FileReader(path))) {
            String s=r.readLine(); return s==null?"":s.trim();
        } catch(Exception e){return "";}
    }
    static long number(String s) {
        try {return Long.parseLong(s.trim());} catch(Exception e){return NA;}
    }
    static long khz(String s) {
        long n=number(s); return n>=10000 && n<=10000000?n:NA;
    }
    // Standard thermal sysfs unit is millidegrees Celsius. Tiny nonzero values on
    // CPU/GPU zones are suspect vendor units; expose raw value, never guess.
    static float celsius(String raw) {
        long n;
        try {n=Long.parseLong(raw.trim());} catch(Exception e){return Float.NaN;}
        return n>=-40000 && n<=150000 && (n<=-1000 || n>=1000)?n/1000f:Float.NaN;
    }
    static boolean cpuZone(String s) {
        String t=s.toLowerCase(Locale.ROOT);
        // cpullc-* is the last-level cache, not a CPU core sensor.
        return t.contains("cpu") && !t.contains("llc") && !t.contains("cache") && !nonTemperatureZone(t);
    }
    static final class Core {
        final int id; String online="?", source="", access="", governor="", policy="";
        long cur=NA, hw=NA, max=NA, min=NA;
        Core(int id){this.id=id;}
    }
    static boolean nonTemperatureZone(String type) {
        String t=type.toLowerCase(Locale.ROOT);
        // Some kernels export protection setpoints as zones, e.g. cpu-hw-trip-0
        // reports 95000 or 105000. Never reject a real sensor just for being hot.
        return t.isEmpty() || t.contains("vbat") || t.contains("ibat") ||
               t.contains("bcl") || t.equals("socd") || t.contains("cooling") ||
               t.contains("trip") || t.contains("thresh") || t.contains("shutdown") ||
               t.contains("critical") || t.contains("hotplug") || t.contains("throttl") ||
               t.contains("freq") || t.contains("capacity") || t.contains("budget") ||
               t.contains("limit") || t.contains("voltage") || t.contains("current");
    }
    static final class Zone {
        final String path,type,raw,access; final float temp;
        Zone(String p,String t,String r,String a){path=p;type=t;raw=r;access=a;temp=nonTemperatureZone(t)?Float.NaN:celsius(r);}
    }
    static final class Reading {
        final List<Core> cores=new ArrayList<>();
        final List<Zone> zones=new ArrayList<>();
        String rootState="未请求";
        int readable(){int n=0;for(Core c:cores)if(c.cur>0)n++;return n;}
        long peak(){long n=NA;for(Core c:cores)n=Math.max(n,c.cur);return n;}
        long mean(){long n=0;int k=0;for(Core c:cores){if("0".equals(c.online))continue;if(c.cur<=0)return NA;n+=c.cur;k++;}return k==0?NA:n/k;}
        Zone hottestCpu() {
            Zone best = null;
            for (Zone z : zones) {
                if (Float.isFinite(z.temp) && cpuZone(z.type) && (best == null || z.temp > best.temp)) best = z;
            }
            return best;
        }
    }
    static final class RootData {
        final Map<String,String> values=new HashMap<>();
        String state="未请求"; long at;
    }
    private static final Pattern CORE=Pattern.compile("cpu[0-9]+"), POLICY=Pattern.compile("policy[0-9]+"), ZONE=Pattern.compile("thermal_zone[0-9]+");
    private static void collect(Set<String> out,String parent,Pattern pattern,RootData root) {
        File[] files=new File(parent).listFiles();
        if(files!=null)for(File f:files)if(pattern.matcher(f.getName()).matches())out.add(f.getAbsolutePath());
        if(root!=null)for(String p:root.values.keySet()) {
            if(!p.startsWith(parent+"/"))continue;
            String name=p.substring(parent.length()+1).split("/",2)[0];
            if(pattern.matcher(name).matches())out.add(parent+"/"+name);
        }
    }
    static Set<Integer> parseCpus(String s) {
        Set<Integer> out=new TreeSet<>();
        for(String token:s.trim().split("[,\\s]+"))try{
            String[] r=token.split("-");int a=Integer.parseInt(r[0]),b=r.length==2?Integer.parseInt(r[1]):a;
            if(a>=0&&b>=a&&b<1024)for(int i=a;i<=b;i++)out.add(i);
        }catch(Exception ignored){}
        return out;
    }
    static String value(String path,RootData root){
        String s=read(path);return !s.isEmpty()?s:root==null?"":root.values.getOrDefault(path,"");
    }
    private static String field(String core,String policy,String f,RootData root,Map<String,String> cache) {
        String key=(policy.isEmpty()?core+"/cpufreq":policy)+"/"+f;
        if(cache.containsKey(key))return cache.get(key);
        String s=read(key);
        if(s.isEmpty()&&!policy.isEmpty())s=read(core+"/cpufreq/"+f);
        if(s.isEmpty()&&root!=null){
            s=root.values.getOrDefault(key,"");
            if(s.isEmpty())s=root.values.getOrDefault(core+"/cpufreq/"+f,"");
        }
        if(!s.isEmpty())cache.put(key,s);
        return s;
    }
    private final Map<Integer,String> policies=new TreeMap<>();
    private final Set<Integer> ids=new TreeSet<>();
    private long topologyAt=-10000;
    private void topology(RootData root) {
        long now=SystemClock.elapsedRealtime();
        if(root==null && now-topologyAt<3000&&!ids.isEmpty())return;
        topologyAt=now;ids.clear();policies.clear();
        ids.addAll(parseCpus(value(CPU+"/present",root)));
        Set<String> dirs=new TreeSet<>();collect(dirs,CPU,CORE,root);
        for(String p:dirs)ids.add(Integer.parseInt(p.substring(p.lastIndexOf("cpu")+3)));
        Set<String> ps=new TreeSet<>();collect(ps,CPU+"/cpufreq",POLICY,root);
        for(String p:ps){
            Set<Integer> members=parseCpus(value(p+"/related_cpus",root));
            if(members.isEmpty())members=parseCpus(value(p+"/affected_cpus",root));
            for(int id:members){ids.add(id);policies.put(id,p);}
        }
    }
    synchronized Reading sample(boolean detail, RootData root) {
        if(root!=null&&SystemClock.elapsedRealtime()-root.at>3500)root=null;
        topology(root);
        Reading r=new Reading(); if(root!=null)r.rootState=root.state;
        Set<Integer> online=parseCpus(value(CPU+"/online",root));
        Map<String,String> fields=new HashMap<>();
        Map<String,Core> sharedScaling=new HashMap<>();
        for(int id:ids){
            Core c=new Core(id);String p=CPU+"/cpu"+id,pol=policies.getOrDefault(id,"");
            c.policy=pol.isEmpty()?"":pol.substring(pol.lastIndexOf('/')+1);
            String o=value(p+"/online",root);
            c.online=!o.isEmpty()?o:!online.isEmpty()?(online.contains(id)?"1":"0"):id==0?"1":"?";
            if(!"0".equals(c.online)){
                String[] names={"cpuinfo_cur_freq","scaling_cur_freq"};
                // Prefer hardware-reported value, then driver-requested/current value.
                for(int pass=0;pass<(root==null?1:2)&&c.cur<=0;pass++)for(String f:names){
                    if(f.equals("scaling_cur_freq")&&!pol.isEmpty()){
                        Core prior=sharedScaling.get(pol);
                        if(prior!=null && prior.access.equals(pass==0?"APP":"ROOT(慢采样)")){
                            c.cur=prior.cur;c.source=prior.source;c.access=prior.access;break;
                        }
                    }
                    String[] paths=f.equals("scaling_cur_freq")&&!pol.isEmpty()?new String[]{pol+"/"+f,p+"/cpufreq/"+f}:new String[]{p+"/cpufreq/"+f,pol.isEmpty()?"":pol+"/"+f};
                    for(String path:paths){if(path.isEmpty())continue;
                        long v=khz(pass==0?read(path):root.values.getOrDefault(path,""));
                        if(v>0){c.cur=v;c.source=f;c.access=pass==0?"APP":"ROOT(慢采样)";break;}
                    }
                    if(c.cur>0)break;
                }
            }
            if(c.cur>0&&c.source.equals("scaling_cur_freq")&&!pol.isEmpty())sharedScaling.putIfAbsent(pol,c);
            if(detail){
                c.hw=khz(field(p,pol,"cpuinfo_max_freq",root,fields));
                c.max=khz(field(p,pol,"scaling_max_freq",root,fields));
                c.min=khz(field(p,pol,"scaling_min_freq",root,fields));
                c.governor=field(p,pol,"scaling_governor",root,fields);
            }
            r.cores.add(c);
        }
        if (detail) readZones(r, false, root);
        return r;
    }

    // The dashboard takes this scan after any slow CPU-load fallback. The stress
    // test still reads the full thermal snapshot as part of its own safety loop.
    static void readZones(Reading r, boolean panel, RootData root) {
        if (root != null && SystemClock.elapsedRealtime() - root.at > 3500) root = null;
        Set<String> zones = new TreeSet<>(Comparator.comparingInt(
                p -> Integer.parseInt(p.substring(p.lastIndexOf("thermal_zone") + 12))));
        collect(zones, TH, ZONE, root);
        for (String p : zones) {
            String type = value(p + "/type", root);
            if (panel) {
                String name = type.toLowerCase(Locale.ROOT);
                if (!cpuZone(name) && !name.contains("gpu") && !name.contains("ddr") && !name.contains("dram")) continue;
            }
            String raw = read(p + "/temp");
            String access = "APP";
            if (raw.isEmpty() && root != null) {
                raw = root.values.getOrDefault(p + "/temp", "");
                access = "ROOT(慢采样)";
            }
            r.zones.add(new Zone(p, type, raw, raw.isEmpty() ? "不可读" : access));
        }
    }
    // Only fixed, read-only commands. The stress test and dashboard have independent opt-ins.
    private static final String SCRIPT="id -u; "
        +"for f in "+CPU+"/present "+CPU+"/online "+CPU+"/cpu[0-9]*/online; do "
        +"[ -r \"$f\" ] && printf '%s|%s\\n' \"$f\" \"$(cat \"$f\" 2>/dev/null)\"; done; "
        +"for d in "+CPU+"/cpu[0-9]*/cpufreq "+CPU+"/cpufreq/policy[0-9]*; do "
        +"for n in "+String.join(" ",FIELDS)+"; do f=\"$d/$n\"; [ -r \"$f\" ] && printf '%s|%s\\n' \"$f\" \"$(cat \"$f\" 2>/dev/null)\"; done; done; "
        +"for d in "+TH+"/thermal_zone[0-9]*; do for n in type temp; do f=\"$d/$n\"; "
        +"[ -r \"$f\" ] && printf '%s|%s\\n' \"$f\" \"$(cat \"$f\" 2>/dev/null)\"; done; done; exit 0";
    static RootData readRoot(){
        RootData r=new RootData();Process p=null;FutureTask<List<String>> reader=null;
        try{
            p=new ProcessBuilder("su","-c",SCRIPT).redirectErrorStream(true).start();
            final Process child=p;
            reader=new FutureTask<>(()->{
                List<String> lines=new ArrayList<>();
                try(BufferedReader br=new BufferedReader(new InputStreamReader(child.getInputStream()))){
                    String l;while((l=br.readLine())!=null){if(lines.size()<4096)lines.add(l);}
                }return lines;
            });
            Thread t=new Thread(reader,"root-read-output");t.setDaemon(true);t.start();
            if(!p.waitFor(2500,TimeUnit.MILLISECONDS)){r.state="su 超时/未授权";return r;}
            List<String> lines=reader.get(500,TimeUnit.MILLISECONDS);
            if(p.exitValue()!=0||!lines.contains("0")){r.state="su 未确认 UID 0";return r;}
            r.state="su UID 0（仅只读）";
            for(String l:lines){int at=l.indexOf('|');if(at>0){String k=l.substring(0,at);if(k.startsWith(CPU+"/")||k.startsWith(TH+"/"))r.values.put(k,l.substring(at+1).trim());}}
        }catch(InterruptedException e){Thread.currentThread().interrupt();r.state="已取消";}
        catch(Exception e){r.state="su 不可用/读取失败";}
        finally{if(p!=null)p.destroyForcibly();if(reader!=null)reader.cancel(true);r.at=SystemClock.elapsedRealtime();}
        return r;
    }
}
