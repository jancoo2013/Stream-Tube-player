package com.jancoo2013.extractorlab;

import java.util.*;
import static com.jancoo2013.extractorlab.RecommendationModel.*;

/** Label policy is independent of all three rankers. No network, Android or external packages. */
public final class RecommendationEvaluation {
    static final long NOW = 300 * DAY;
    static final int K = 10;
    static final String[][] TOPICS = {
        {"орбита","телескоп","звезда"}, {"фреза","станок","металл"},
        {"garden","orchid","flower"}, {"sonata","piano","chord"},
        {"receta","cocina","arroz"}, {"מסלול","טיול","מפה"}
    };
    static final String[] EDITIONS = {"studio","field","notes","guide","workshop","review","series","practice"};
    static final Map<String,Integer> labels = new HashMap<>();
    static final List<Candidate> pool = new ArrayList<>();
    static final Map<String,Integer> frequency = new HashMap<>();
    static final Map<String,Double> aggregate = new TreeMap<>();
    static int scenarios;
    static Item video(int topic,int index,boolean training) {
        String[] words = TOPICS[topic];
        // Some channels publish two unrelated topics. Three in four uploads use a held-out channel.
        String channel = index % 4 == 0 || training ? "mixed-"+(topic/2) : "new-"+topic+"-"+(index%5);
        String title = words[index%3]+" "+words[(index+1)%3]+" "+EDITIONS[index%8]+" "+(char)('a'+index%26);
        String id=(training?"train":"test")+"-"+topic+"-"+index;
        return item(id,channel,title,null,null,300+index*37,NOW-(index*17L+topic*3L)%50*DAY);
    }
    static void train(List<Evidence> history,int topic,int sessions,long last) {
        for(int i=0;i<sessions;i++) {
            Item item=video(topic,i,true);
            history.add(new Evidence(item,watchStrength(180_000,180_000,210_000,false),last-(sessions-i-1)*DAY));
        }
    }
    static List<Candidate> order(String method,List<Evidence> history,long now,double exploration) {
        Profile p=new Profile(history,now);
        if(method.equals("adaptive") || method.equals("public-mmr")) return select(pool,
            method.equals("adaptive") ? p : new Profile(List.of(),now),null,method.equals("adaptive"),Set.of(),Set.of(),now,exploration,K).rows().stream()
            .map(Score::candidate).toList();
        frequency.clear();
        for(Evidence e:history) frequency.merge(e.item().channel(),1,Integer::sum);
        Comparator<Candidate> fresh=Comparator.<Candidate>comparingLong(c->c.item().published()).reversed()
            .thenComparing(c->c.item().id());
        Comparator<Candidate> order=method.equals("frequency")
            ? Comparator.<Candidate>comparingInt(c->frequency.getOrDefault(c.item().channel(),0)).reversed().thenComparing(fresh) : fresh;
        return pool.stream().sorted(order).limit(K).toList();
    }
    static double log2(double x) { return Math.log(x)/Math.log(2); }
    static void scenario(String name,List<Evidence> history,Set<Integer> relevant,long now) {
        scenarios++;
        for(String method:List.of("public","public-mmr","frequency","adaptive")) {
            List<Candidate> result=order(method,history,now,.20);
            Set<Integer> covered=new HashSet<>();
            Set<String> known=new HashSet<>();
            for(Evidence e:history) known.add(e.item().channel());
            Map<String,Integer> channels=new HashMap<>();
            double hits=0, dcg=0, ideal=0, unfamiliar=0;
            for(int i=0;i<K;i++) {
                Item v=result.get(i).item();
                if(!known.contains(v.channel())) unfamiliar++;
                channels.merge(v.channel(),1,Integer::sum);
                int topic=labels.get(v.id());
                if(relevant.contains(topic)) { hits++; dcg+=1/log2(i+2); covered.add(topic); }
                ideal+=1/log2(i+2);
            }
            long positives=labels.values().stream().filter(relevant::contains).count();
            double[] metrics={hits/K,hits/positives,dcg/ideal,(double)covered.size()/relevant.size(),
                (double)Collections.max(channels.values())/K,unfamiliar/K};
            System.out.printf(Locale.ROOT,"%-11s %-10s",name,method);
            for(int i=0;i<metrics.length;i++) { aggregate.merge(method+i,metrics[i],Double::sum); System.out.printf(Locale.ROOT," %6.3f",metrics[i]); }
            System.out.println();
        }
    }
    static void check(boolean value,String message) { if(!value) throw new AssertionError(message); }
    static int count(List<Candidate> list,int label) { return (int) list.stream().filter(c->labels.get(c.item().id())==label).count(); }
    static void progressiveLearning() {
        Item video = video(0, 0, true);
        double opening = watchStrength(0, 0, 300_000, false);
        double accidental = watchStrength(4_999, 4_999, 300_000, true);
        check(opening == 0 && accidental == 0, "accidental openings carry no evidence");
        check(watchStrength(20_000, 0, 300_000, false) == 0, "no covered media");
        Profile empty = new Profile(List.of(new Evidence(video, opening, NOW)), NOW);
        check(empty.recent.isEmpty() && empty.longTerm.isEmpty(), "no learned keys from zero evidence");

        var weak = viewingSignal(20_000, 20_000, 300_000);
        check(weak.level() == ViewingLevel.WEAK && weak.strength() > 0,
            "weak curiosity is recognized but does not enter the persisted profile");
        check(watchStrength(20_000, 20_000, 300_000, false) == 0,
            "weak visits carry no persistent channel or topic evidence");
        check(viewingSignal(99_999, 99_999, 300_000).level() == ViewingLevel.WEAK,
            "coverage below one third is not meaningful");
        double first = watchStrength(100_000, 100_000, 300_000, false);
        double stronger = watchStrength(150_000, 150_000, 300_000, false);
        double strongest = watchStrength(240_000, 240_000, 300_000, false);
        double repeated = watchStrength(240_000, 240_000, 300_000, true);
        check(viewingSignal(100_000, 100_000, 300_000).level() == ViewingLevel.MODERATE &&
            viewingSignal(150_000, 150_000, 300_000).level() == ViewingLevel.STRONG &&
            viewingSignal(240_000, 240_000, 300_000).level() == ViewingLevel.VERY_STRONG,
            "approved coverage boundaries");
        Profile started = new Profile(List.of(new Evidence(video, first, NOW)), NOW);
        check(started.affinity("t:орбита") > 0, "first meaningful session contributes");
        check(strongest > stronger && stronger > first && first > weak.strength(),
            "increasing genuine coverage strengthens the signal");
        check(repeated > 0 && repeated < strongest, "independent repeats have diminishing returns");
        Profile twice = new Profile(List.of(new Evidence(video, strongest, NOW),
            new Evidence(video, repeated, NOW)), NOW);
        Profile once = new Profile(List.of(new Evidence(video, strongest, NOW)), NOW);
        check(twice.affinity("t:орбита") > once.affinity("t:орбита"),
            "a second meaningful visit still reinforces the interest");
    }
    static void transport() {
        ViewingMeter m=new ViewingMeter();
        m.anchor(0,0); m.running=true; m.sample(60_000,60_000);
        m.anchor(60_000,3_000_000); m.seeks++;
        m.speed=2; m.inBackground=true; m.sample(70_000,3_020_000);
        m.anchor(70_000,3_080_000); m.skips++;
        m.running=false; m.sample(90_000,3_080_000); m.running=true;
        m.anchor(90_000,0); m.sample(100_000,20_000);
        check(m.active==80_000 && m.media==100_000 && m.unique==80_000 && m.background==20_000,"N7 transport");
    }
    public static void main(String[] args) {
        for(int t=0;t<TOPICS.length;t++) for(int i=0;i<24;i++) {
            Item v=video(t,i,false); labels.put(v.id(),t); pool.add(new Candidate(v,false,false,false));
        }
        System.out.println("scenario    method         P@10    R@10   NDCG  coverage maxChan novelty");
        List<Evidence> one=new ArrayList<>(); train(one,0,12,NOW);
        scenario("single",one,Set.of(0),NOW);
        check(count(order("adaptive",one,NOW,.2),0)>count(order("public",one,NOW,.2),0),"N2");
        List<Evidence> multi=new ArrayList<>(one); train(multi,2,10,NOW); train(multi,4,8,NOW);
        scenario("multiple",multi,Set.of(0,2,4),NOW);
        var mixed=order("adaptive",multi,NOW,.2);
        for(int t:List.of(0,2,4)) check(count(mixed,t)>0,"N3");
        var emerging=new ArrayList<>(one);
        int enters=-1;
        for(int d=0;d<=10;d++) {
            if(d>0) train(emerging,3,1,NOW+d*DAY);
            if(count(order("adaptive",emerging,NOW+d*DAY,.2),3)>0 && enters<0) enters=d;
        }
        check(enters>0 && enters<=5,"N4 emergence");
        scenario("emerging",emerging,Set.of(0,3),NOW+10*DAY);
        List<Evidence> old=new ArrayList<>(one); train(old,2,12,NOW+90*DAY);
        Profile before=new Profile(one,NOW), after=new Profile(old,NOW+90*DAY);
        check(after.affinity("t:орбита")<before.affinity("t:орбита") && after.affinity("t:garden")>after.affinity("t:орбита"),"N5");
        scenario("decay",old,Set.of(2),NOW+90*DAY);
        var accidental=new ArrayList<>(one);
        accidental.add(new Evidence(video(5,0,true),watchStrength(1500,1500,600_000,false),NOW));
        check(count(order("adaptive",accidental,NOW,.2),0)>=count(order("adaptive",one,NOW,.2),0)-1,"N6");
        scenario("interrupted",accidental,Set.of(0),NOW);
        Profile profile=new Profile(multi,NOW);
        Item hidden=mixed.get(0).item(); String blocked=mixed.get(1).item().channel();
        var filtered=select(pool,profile,null,true,Set.of(hidden.id()),Set.of(blocked),NOW,.2,10);
        check(filtered.rows().stream().noneMatch(s->s.candidate().item().id().equals(hidden.id()) || s.candidate().item().channel().equals(blocked)),"N8");
        check(mixed.stream().map(c->c.item().channel()).distinct().count()>=4,"N9");
        check(!select(pool,new Profile(List.of(),NOW),null,false,Set.of(),Set.of(),NOW,.2,10).rows().isEmpty(),"N1");
        check(similarity(item("","","ЁЛКА","",null,0,0),item("","","елка","",null,0,0))==1,"normalization");
        progressiveLearning();
        transport();
        for(String method:List.of("public","public-mmr","frequency","adaptive")) {
            System.out.printf(Locale.ROOT,"%-11s %-10s","mean",method);
            for(int i=0;i<6;i++) System.out.printf(Locale.ROOT," %6.3f",aggregate.get(method+i)/scenarios);
            System.out.println();
        }
        System.out.println("New topic entered top ten after "+enters+" meaningful session(s).");
        for(double e:List.of(.10,.20,.30)) {
            var ranks=order("adaptive",multi,NOW,e);
            System.out.printf(Locale.ROOT,"explore %.2f: relevant %d/10, channels %d%n",e,
                count(ranks,0)+count(ranks,2)+count(ranks,4),ranks.stream().map(c->c.item().channel()).distinct().count());
        }
        long[] times=new long[40];
        for(int i=-10;i<times.length;i++) {
            long start=System.nanoTime(); select(pool,profile,null,true,Set.of(),Set.of(),NOW,.2,60);
            if(i>=0) times[i]=System.nanoTime()-start;
        }
        Arrays.sort(times);
        System.out.printf(Locale.ROOT,"Host selection %d candidates, top 60: median %.2f ms, p95 %.2f ms.%n",pool.size(),times[20]/1e6,times[37]/1e6);
    }
}
