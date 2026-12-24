package claudectl;

import arc.*;
import arc.files.*;
import arc.struct.*;
import arc.util.*;
import arc.util.io.*;
import mindustry.ctype.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.environment.*;
import mindustry.world.meta.*;

import java.util.regex.*;

import static mindustry.Vars.*;

/**
 * One line of chat as a wish out of a closed list, or nothing. A line is cut into clauses and a clause into words;
 * every word is one letter ("缺玻璃了" is LT), and a clause counts only when shapes made of those letters cover all of it.
 * So a single word that is not known here makes the clause ordinary talk, and nothing outside the list can be asked for.
 */
public class Ask{
    public enum Kind{ MORE, ENOUGH, STOP, RESUME, PREPARE, STATUS, YES, NO, OPEN, CLOSE }

    public Kind kind;
    public @Nullable Item item;
    public @Nullable Liquid liquid;
    public boolean power;
    public @Nullable UnitType unit;
    /** 1 to 5, 0 when no tier was named */
    public int tier;
    public @Nullable Block block;
    /** 0 when not said */
    public float amount;
    public boolean perMinute;
    /** the part of the line that named the thing, as it was typed */
    public String words = "";
    /** what was meant when the name fits several things equally well; then all of the above is empty */
    public final Seq<UnlockableContent> maybe = new Seq<>();

    /**
     * What a word does in a wish, one letter each:
     * W want, before the thing   w want, on either side   M build   m make, loosely   L too little   O all gone   E enough   F full
     * B don't   h halt   C go on   P get ready   p the same, for units only   K may I, could you   k can   Q question   J there is   r how come
     * D done   t built   d ready   G how far   g the same, with a thing only   V what   Z a whole question   e the "呢" of "玻璃呢"
     * S a line or factory of it   U counts lines   o work, stuff   i "is it that", in front   a begin   b how about   A and   R per minute   s per second   _ says nothing   ? means something else
     */
    static final String[] vocabulary = {
        "W要|就要|想要|更多|跪求|补充|补给|需要|急需|需|求|来|给|给我|多|再|补|加|攒|存|囤|攒料|攒材料|多来|再来|来波|need|needs|need to|want|want to|get|give|give me|more|add|another|have to|save up for|could use|提到|加到|升到|补到|造到|gimme|moar|id like",
        "w来点|来些|来多点|上点|加点|补点|补充点|补一下|补一补|几条|几座|几套|几排|多点|多来点|再来点|再补点|再加点|再多点|也要|也来点|加大|增产|扩产|扩大|提高|提升|提一下|提上去|提上来|优先|翻倍|加倍|双倍|高点|安排|安排上|拉满|续上|跟上|please|pls|plz",
        "M造|建|建造|制造|修建|施工|生产|build|make|produce|craft|building|making|producing|crafting|build up|set up",
        "m搞|起|做|整|弄|产|铺|摆|炼|发|搞起|挖|开采|采集|合成|加工",
        "L缺|就缺|就差|就是缺|缺少|短缺|紧缺|稀缺|奇缺|急缺|缺货|缺口|不够|要不够|不够用|不够烧|不够多|不太够|不大够|不怎么够|不咋够|不多了|剩不多|没剩多少|没多少|剩一点|不足|少|少了|太少|偏少|低|太低|偏低|告急|告罄|紧张|吃紧|跟不上|供不上|供应不上|顶不住|撑不住|扛不住|慢|慢了|太慢|需求大|需求很大|消耗太快|消耗太大|掉得快|有问题|出问题|差|low|low on|lack|lacking|short on|short of|not enough|isnt enough|is not enough|arent enough|shortage|insufficient|dont have enough",
        "O没|没有|木有|没得|没了|没有了|无|没货|没存货|没库存|没剩|不剩|用完|用光|用没了|烧完|花光|耗尽|耗光|见底|归零|清零|空了|断了|断供|断货|no|out of|ran out of|running out of|run out of|all out of|running out|run out|ran out|dont have|have no|has no|got no|gone|zero",
        "E够|够了|够用|足够|充足|够多|够多了|管够|用不完|不缺|不差|可以了|行了|多了|太多|太多了|过多|过剩|多到|多得|enough|too much|too many|plenty of|have enough|has enough|have too much",
        "F满|满了|爆仓|溢出|溢出来|堆满|爆满|装不下|放不下|full",
        "B别|不要|不用|不用管|别管|不许|不准|禁止|不必|不需要|不想要|甭|少造|少搞|少弄|少来点|不造|不建|无需|dont|do not|dont need|no need for|no need to",
        "h停|停下|停下来|停手|停工|停一下|停一停|停掉|停止|暂停|可以停了|打住|stop|halt|pause",
        "C继续|接着|恢复|开工|动工|复工|接着干|继续干|接着干活|继续干活|继续施工|continue|go on|resume|carry on|keep|keep on|keep going",
        "P准备|预备|筹备|prepare|prepare for|get ready for|save for",
        "p出|冲|冲刺|上|爬|升|升级|走|go for|go|rush|time for",
        "a开始|start|starting",
        "b要不|不如|要不要|how about|why not",
        "k能|can",
        "K可以|能不能|可不可以|能否|可否|麻烦|帮忙|帮我|帮|帮个忙|好吗|行吗|好不好|行不行|可以吗|can you|could you|can we|could we|would you|will you|you can|you may|can someone|can anyone|could someone",
        "Q吗|么|了没",
        "i是不是|是否|有没有|do we|are we|is the|are the|is there|do you|have we",
        "J有|have|has",
        "r怎么|咋|为什么|为啥|为何|why",
        "D好了|完了|造好|造完|建好|建完|做好|做完|搞好|弄好|搞完|弄完|搞定|完工|完成|做了|ready|done|finished",
        "t造了|建了|built",
        "d准备好|准备好了",
        "G怎么样|咋样|好了没|好没|好了没有|够不够|够没够|够了没|缺不缺|多久|要多久|还要多久|到哪|到哪了|到哪一步|进度|how long|什么进度|啥进度|进展|什么时候好|什么时候能好|啥时候好|啥时候能好|几时好|how is it going|hows it going|progress|status|eta",
        "g怎样|如何|有多少|多少|还有多少|还剩多少|剩多少|how is|hows|how is the|hows the|how much|how many",
        "V什么|啥|哪些|哪种",
        "o东西|材料|料|资源|活|手里的|手头的|工作|一切|everything|stuff|things|work|working",
        "Z需要什么|需要啥|要什么|要啥|还要什么|多久能好|多久好|whats missing|what is missing|what do we need|what do you need|what are we missing|what is needed|whats needed|what are you building|how far are you|are you done",
        "e呢",
        "S厂|线|产线|生产线|流水线|工厂|车间|产能|产量|库存|储备|供应|情况|矿|兵|单位|factory|factories|line|lines|production|supply|unit|units",
        "U条|座|家|套|排",
        "A和|跟|与|及|以及|还有|另外|、|/|+|&|and|plus|or",
        "R每分钟|每分|一分钟|1分钟|/分钟|/分|/min|/m|/minute|per minute|per min|a minute|a min",
        "s每秒|每秒钟|一秒|1秒|/秒|/s|/sec|per second|per sec|a second",
        "_了|啊|呀|吧|哈|哦|噢|喔|啦|咯|喽|呗|嘛|哇|诶|欸|哎|唉|嘿|喂|呃|额|嗯|恩|哟|呜|滴|哒|的|得|地|是|在|正在|都|也|又|还|那就|先|全|全部|所有|把|将|让|那|那个|这|这个|这里|这边|那边|这儿|我|我们|咱|咱们|俺|你|您|你们|大|小",
        "_点|些|一点|一些|一下|个|台|只|架|艘|份|几个|几台|几千|几百|片|堆|批|一批|一堆|等|等一下|谁把|块|快|快要|快点|赶紧|赶快|尽快|速度|马上|立刻|立即|现在|目前|眼下|仍然|依然|再次|始终|最近|该|是时候|注意|记得|别忘了|尽量|有空|顺手|回头|怎么办|咋办|暂时|已经|刚刚|待会|等会|一会|一会儿|等下|一直|老是|总是|今天|这把|这局|我家|家里|基地|基地里|仓库里|前线|后期|前期",
        "_真|真的|真是|好像|貌似|似乎|感觉|觉得|我说|我是说|听我说|想|打算|好|好的|行|对|太|很|挺|蛮|最|更|更加|比较|相当|尤其|尤其是|特别是|这么|那么|有点|有些|稍微|略|非常|特别|超级|超|严重|极度|极其|十分|急|急着|着急|请|请问|至少|最少|起码|大概|大约|左右|差不多|可能|其实|顺便|然后|而且|但是|不过|最好|还是|务必|一定|主要|主要是|关键|关键是|问题是|确实|的确|明显|果然|居然|竟然|恐怕|也许|应该|看来|看样子|估计|反正|毕竟|同时|并且|可是|因为|所以|首先|接下来|下一步|很多|许多|好多|大量|大批|连|去|没事|没事了|离谱|夸张|用了|烧了|厉害|要命|慌|疯了|想办法|过来|起来|上来|出来|走起|死|死了|要死",
        "_大哥|大佬|哥|哥们|老哥|兄弟|兄弟们|老大|老板|各位|朋友们|宝|亲|姐|老师|大家|加油|救命|救救|卧槽|我靠|我去|我擦|我草|草|靠|妈的|淦|糟了|糟糕|完蛋|谢谢|多谢|感谢|辛苦|哈喽|家人们|拜托|求求|求求你|求你|求你了|btw|well|oh|hey|hi|guys|bro|man|dude|lol|lmao|xd|qwq|qaq|orz|tmd|woc|md|hh|hhh|www|ok|okay|yes|yeah|thanks|thx|ty",
        "_we|i|us|me|the|a|an|is|are|was|were|thats|should|all|wait|hold on|way|much|going|got|im|there|some|any|of|for|really|very|so|super|just|now|asap|quick|quickly|fast|still|also|too|again|here|left|lets|let us|it|at|our|my|with|running|a bit|a lot|alot|then|but|right now|i think",
        "?停了|是我|是你|是谁|造的|做的|建的|也行|就行|都行|也好|就好|是用|是用来|来电|没缺|没有缺|没够|没有不够|没不够|是什么|是啥|怎么造|怎么做|怎么搞|怎么建|什么时候|不行|不少|不多|不是|来了|差点|差评|make it|make sure|stop it|no more|no way|how to",
    };

    /** Shapes of a wish in those letters, tried in this order, long ones first; # is a list of things. With a group ( ) only the things in it are meant. */
    private static final Object[][] shapes = {
        {Kind.STATUS, "[LO]+#[Qq]+", "#W?[LOEFDdth]+[Qq]+", "#[EDdt]Oq*", "i[LOEDJW]*#[LOED]*[Qq]*", "[JAWwMm]+#J?Qq*", "#a?[Mm]+Qq*", "#JQq*", "[JMmPpWwDt]*#[JWwMmDtLOPp]*[Gg]+[Qq]*",
            "[LWJ]?[Gg]+#[EDLQqiJ]*", "[PWpwMm]+#[LWwpMmJ]*V+q*", "#[LWpMm]+V+[Qq]*"},
        {Kind.STATUS, "[MmDtSPW]?G+[QqD]*", "[MmDtSL]g+q*", "[LM]Vo?q*", "JV[LM]o?[Qq]*", "[Dt][OQq]+", "Zq*"},
        {Kind.MORE, "Bh[Mm]*#", "#Bh[Mm]*", "(?:[KCWwPpMm]*[MPp][KCWwPpMm]*)?#([LO]+#)", "W?[LO]+o?#[LO]*K?(?:W?N)?", "r[LO]+#q*", "r#[LO]+q*", "#r?[CWMm]*[LO]+N?", "#r[LO]+q*",
            "[KCPWwMmp]*[WwMmPp][KC]*#[wWMmKp]*q*", "K[KCPWwMmp]*[WwMmPp][KCPWwMmp]*#K?[Qq]*", "k[KCPWwMmp]+#K?[Qq]+", "#[CKPWwp]*[wMmP][wMmKP]*N?q*", "#[KC]*W+N", "^(?:#e)+q*$"},
        {Kind.ENOUGH, "#[WMm]*[EF]+", "[EF]+#", "K*[Bh]+[KWwMmCPp]*#", "[Kk]+[Bh]+[KWwMmCPp]*#K?[Qq]+", "#[KC]*[Bh]+[KWwMmDtCPp]*"},
        {Kind.STOP, "[Kk]*h+M*o*[KQq]*", "[Kk]*B[KCW]*[Mt]+o*[KQq]*"},
        {Kind.RESUME, "[Kk]*C+[KMm]*", "K*aM+", "Bh[Mm]*", "Kt"},
        //says nothing by itself: "快造点", "可以，", "行了，"
        {null, "[CKWwP]*[wMm]+[KDq]*", "[CKWwP]+o", "[KDta]", "^Bq*$", "^E(?=[ChB])", "b(?=[KWwMmPphBa])"},
    };
    private static final String list = "(?:N?TS?(?:[NA]{0,3}TS?)*N?)";
    private static final Pattern bare = Pattern.compile(list);
    private static final Pattern[][] patterns = new Pattern[shapes.length][];
    static{
        for(int i = 0; i < shapes.length; i++){
            patterns[i] = new Pattern[shapes[i].length - 1];
            for(int k = 1; k < shapes[i].length; k++) patterns[i][k - 1] = Pattern.compile(((String)shapes[i][k]).replace("#", list));
        }
    }

    private static final String
        crowd = "(?:大家|谁|所有人|全部人|任何人|每个人|人|他们|她们|别人|其他人|队友们?|朋友们|兄弟们)",
        speak = "(?:喊|说|叫|讲|指挥|许愿|点单|下单|提|提要求|下命令|发话|命令|用|使唤)(?:话|你)?",
        around = "(?:那|以后|现在|从现在起|从现在开始|接下来|之后|好|行|你|的|吧|了|啊|也|就)*",
        them = "(?:everyone|everybody|anyone|anybody|them|others|all)";
    private static final Pattern
        ends = Pattern.compile("[,，。!！;；:：~…\\n]+|\\.(?!\\d)|(?<=\\?)(?!\\?)"),
        blank = Pattern.compile("(?<=[^\\x00-\\x7f]) +(?!\\d)|(?<!\\d) +(?=[^\\x00-\\x7f])"),
        self = Pattern.compile("@?(?:[^\\s@,，。!！]{1,8}家的)?(?:claude|克劳德)|机器人|@(?:all|everyone|所有人|全体成员|大家)"),
        //"核心里没硅了": where, not what
        place = Pattern.compile("(?:核心|仓库|容器|炮台|炮塔|炮|工厂|机器)(?:里面?)?(?=[还又都也快缺没差少的])|[给往](?:核心|仓库|容器|炮台|炮塔|炮|工厂|机器)(?:里面?)?"),
        quoted = Pattern.compile("[\"“「『][^\"”」』]*[\"”」』]"),
        //a tale, a joke or a supposition: nothing in the whole line is meant
        tale = Pattern.compile("[他她谁你人]们?都?(?:说|讲)|听说|据说|说是|说:|(?<![主只需])要是|如果|假如|假设|若是|倘若|万一|除非|一旦|的话|时候再|的时候|幸好|幸亏|差点|骗|开玩笑|逗你|说着玩|才怪|瞎说|乱说|假的|比如|例如|\\b(?:if|unless|when|suppose|imagine|said|says|kidding|jk|joking)\\b"),
        //somebody else's trouble
        theirs = Pattern.compile("对面|敌|对方|(?<!其)他|她|红队|enem|\\b(?:they|their|he|she|his|her)\\b"),
        yes = Pattern.compile("(?:那|就)*(?:(?:可以|可|好|行|嗯|恩|对|是|没错|就这样|就这么(?:干|办|定)|准了|准奏|批准|同意|没问题|没意见|当然|必须|确定|确认|ok|okay|okk|yes|yep|yeah|yea|yup|sure|kk|roger|fine|goahead|doit|noproblem|👍|👌|✅|🆗)(?:的|啊|呀|哦|噢|哈|嘞|滴|哒|呢|呗|哟|please|pls)*吧?)+(?:你?(?:造|建|搞|弄|来|开始|动手)吧)?|造|建|(?:造|建|动手)吧|y"),
        no = Pattern.compile("(?:先|还是|那|就|暂时|嗯)*(?:(?:不|不行|不要|不用|不必|不可以|不可|不同意|别|算了|拒绝|没必要|免|拉倒|no|nope|nah|notnow|👎|❌|🙅)(?:了|啦|啊|呀|哦|吧|哈|嘛|thanks)*)+|n"),
        open = Pattern.compile(around + "(?:(?:让|允许)?" + crowd + "(?:说的?话?)?[都也]*(?:能|可以|可)?" + speak + "|" + crowd + "(?:" + speak + ")?(?:的话?)?[都也]*(?:行|可以|算|算数|听|管用)|[都也]?(?:可以)?听" + crowd
            + "的话?(?:也行|就行|都行|也可以)?|" + them + "can(?:ask|talk|order|say|command)|listento" + them + "(?:too)?)" + around),
        close = Pattern.compile(around + "(?:(?:只|仅|只能|只准|只许|只需要?)听我(?:一个人|一个|自己)?(?:的话?|指挥|说的)(?:就行)?|只有?我(?:一个人?)?(?:能|可以)" + speak + "|(?:别|不要|不用|不许|不准|不能|不让)[再去让]?(?:听|理|管|鸟)?" + crowd + "(?:说的|的话|的|" + speak
            + ")?|(?:除了我)?" + crowd + "(?:" + speak + ")?(?:的话?)?都?(?:不行|不算|不听|别听|不要听)|(?:onlylistento|listenonlyto)me|listentomeonly|(?:donot|dont)listento" + them + "(?:else)?)" + around),
        number = Pattern.compile("(\\d+(?:\\.\\d+)?) ?(k(?![a-z])|w(?![a-z])|千|万|百)?|[一二两三四五六七八九十][一二两三四五六七八九十百千万零]*"),
        level = Pattern.compile("(?:t|tier) ?([1-5])(?![\\d.])|([1-5一二三四五])[级阶]");

    /** Reads the names from the game's files, about a quarter of a second, once. Otherwise the first line does it. */
    public static void load(){
        Names.load();
        parse("缺玻璃了");
    }

    /** The first wish in the line, null when there is none. */
    public static @Nullable Ask parse(String line){
        Seq<Ask> l = parseAll(line);
        return l.isEmpty() ? null : l.first();
    }

    /** Every wish in the line in the order they were said. */
    public static Seq<Ask> parseAll(String line){
        Seq<Ask> out = new Seq<>();
        if(line == null || line.length() > 400) return out;
        Text t = new Text(line);
        String s = blanked(self, t.s), tight = tight(s);
        boolean ja = yes.matcher(tight).matches();
        if(ja || no.matcher(tight).matches()) return out.add(new Ask(ja ? Kind.YES : Kind.NO));
        Kind who = gate(tight);
        if(who != null) return out.add(new Ask(who));
        //a line for one other player, or one that is not meant
        if(s.indexOf('@') >= 0 || tale.matcher(s).find()) return out;
        //":metaglass:" is how the game lets one type its little pictures, "停电了" is the same as "没电了"
        s = blanked(place, s).replaceAll(":([a-z][a-z0-9 ]*):", " $1 ").replaceAll("[停断跳掉](?=电(?![话脑池影灯]))", "缺").replaceAll("的(?=怎么样|咋样|如何)", "得");
        s = quoted.matcher(s).replaceAll(m -> "\"" + " ".repeat(m.end() - m.start() - 1));

        Seq<Clause> l = new Seq<>();
        Matcher m = ends.matcher(s);
        for(int from = 0, to; from <= s.length(); from = to < s.length() ? m.end() : to + 1){
            to = m.find() ? m.start() : s.length();
            Clause c = new Clause(t, s, from, to);
            //one that is not understood is tried again in the pieces between its blanks: "老板 缺玻璃"
            if(c.known || c.theirs) l.add(c);
            else{
                Matcher b = blank.matcher(s).region(from, to);
                for(int a = from; a <= to; ){
                    boolean cut = b.find();
                    l.add(new Clause(t, s, a, cut ? b.start() : to));
                    a = cut ? b.end() : to + 1;
                }
            }
        }
        boolean clear = !l.contains(c -> !c.known);
        for(int i = 0; i < l.size; i++){
            Clause c = l.get(i);
            c.lean(l, i);
            for(Ask a : c.asks){
                //"继续" to somebody who fights is not for the builder
                if(a.kind == Kind.RESUME && !clear && !c.has('M')) continue;
                //"玻璃够了，别造了" and "停，别造玻璃了" are about the glass alone, "玻璃够了，都停下" is not
                Ask was = out.isEmpty() ? null : out.peek();
                if(was != null && was.kind == Kind.ENOUGH && a.kind == Kind.STOP && !c.whole) continue;
                if(was != null && was.kind == Kind.STOP && a.kind == Kind.ENOUGH) out.pop();
                if(!out.contains(a::same)) out.add(a);
            }
        }
        return out;
    }

    private Ask(Kind kind){ this.kind = kind; }

    private boolean same(Ask o){
        return kind == o.kind && item == o.item && liquid == o.liquid && power == o.power && unit == o.unit && tier == o.tier && block == o.block && maybe.equals(o.maybe);
    }

    private boolean nothing(){
        return item == null && liquid == null && !power && !big() && maybe.isEmpty();
    }

    /** a unit or a building, not a material */
    private boolean big(){
        return unit != null || tier > 0 || block != null || maybe.any() && (maybe.first() instanceof UnitType || maybe.first() instanceof Block);
    }

    private static String blanked(Pattern p, String s){
        return p.matcher(s).replaceAll(m -> " ".repeat(m.end() - m.start()));
    }

    /** who may give wishes from now on */
    private static @Nullable Kind gate(String tight){
        return open.matcher(tight).matches() ? Kind.OPEN : close.matcher(tight).matches() ? Kind.CLOSE : null;
    }

    /** without blanks and marks that say nothing */
    private static String tight(String s){
        return s.replaceAll("[\\s,，.。!！~…、;；]+", "");
    }

    static boolean latin(char c){ return c < 128 && Character.isLetter(c); }

    /** A line as it is compared: small letters, simplified characters, the same one never twice in a row. With the way back to what was typed. */
    static class Text{
        /** traditional and simplified by turns; only shapes, the words of both kinds of Chinese come from the game */
        private static final String pairs = "夠够沒没電电來来點点鈦钛鉛铅銅铜釷钍鎢钨鈹铍鋼钢織织廢废礦矿產产線线條条聽听誰谁們们準准備备進进還还麼么樣样嗎吗關关別别繼继續续開开個个兩两萬万級级陣阵單单極极衝冲擊击應应爐炉幾几讓让給给對对滿满過过東东說说話话幫帮這这邊边裡里裏里後后時时間间彈弹煉炼廠厂機机塊块總总補补請请謝谢搶抢隻只專专壞坏戰战敵敌佈布氫氢鎵镓凍冻頂顶飛飞艦舰無无爾尔瑪玛貝贝龍龙鯨鲸魚鱼號号壓压縮缩鑽钻頭头達达導导倉仓庫库儲储質质驅驱動动終终處处穩稳現现將将買买賣卖顆颗狀状況况緊紧趕赶馬马盡尽貨货斷断盪荡蝕蚀環环權权災灾鴉鸦鐵铁統统轉转採采團团離离結结夾夹雙双連连帶带層层牆墙變变氣气汙污莢荚脈脉類类體体際际轟轰築筑衛卫運运輸输護护鬚须島岛烏乌嚴严潰溃賜赐禍祸掙挣脫脱甦苏發发擴扩張张裝装蟲虫視视礫砾鹽盐頁页窯窑燒烧紋纹樹树屬属損损磚砖疊叠熱热漿浆門门砲炮樞枢紐纽訊讯強强燈灯編编節节渦涡輪轮養养虛虚嘯啸齊齐傳传橋桥陽阳維维迴回颶飓風风儀仪毀毁陸陆軍军載载隕陨黃黄綠绿紅红噴喷藍蓝鮮鲜豔艳堝埚鏈链學学鑿凿壘垒昇升華华餘余車车組组構构畫画譴谴邏逻輯辑顯显鋪铺記记憶忆臨临剛刚鍋锅煩烦長长當当經经該该寶宝與与爲为為为亂乱虧亏親亲僅仅從从會会兒儿辦办務务勞劳臥卧卻却厲厉臺台喫吃唄呗員员嗚呜噠哒喲哟喚唤嘍喽復复媽妈實实師师幹干歸归願愿託托揮挥據据擺摆撐撑攢攒數数暫暂瘋疯確确種种籌筹約约絕绝腦脑藥药見见覺觉認认講讲許许設设評评資资鍾钟鐘钟錯错問问隊队階阶順顺須须預预題题額额騙骗鳥鸟砂沙";
        private static final char[] simple = new char[0x10000];
        static{
            for(int i = 0; i < simple.length; i++) simple[i] = Character.toLowerCase((char)(i >= '！' && i <= '～' ? i - 0xfee0 : i));
            for(int i = 0; i < pairs.length(); i += 2) simple[pairs.charAt(i)] = pairs.charAt(i + 1);
            for(char c : "\t\r　-_".toCharArray()) simple[c] = ' ';
            for(char c : "\u200d\ufe0f'’`".toCharArray()) simple[c] = 0;
        }

        final String raw, s;
        final int[] at;
        /** typed in traditional characters */
        boolean old;

        Text(String line){
            raw = Strings.stripColors(line);
            StringBuilder b = new StringBuilder(raw.length());
            at = new int[raw.length() + 1];
            for(int i = 0; i < raw.length(); i++){
                char c = simple[raw.charAt(i)];
                if(c == 0 || b.length() > 0 && b.charAt(b.length() - 1) == c && (c == ' ' || c >= '\u3400' && c <= '\u9fff')) continue;
                old |= c > 127 && c != raw.charAt(i) && raw.charAt(i) != '砂';
                at[b.length()] = i;
                b.append(c);
            }
            at[b.length()] = raw.length();
            s = b.toString();
        }

        String typed(int from, int to){ return raw.substring(at[from], at[to]).trim(); }
    }

    /** One clause: its words, their letters and the wishes in them. */
    private static class Clause{
        final Text text;
        final String s;
        final Seq<Ask> asks = new Seq<>();
        /** every word is one that can belong to a wish, and together they make sense as one */
        boolean known;
        final boolean theirs;
        /** it says "all" */
        final boolean whole;
        private boolean perMinute;
        private float times = 1f;
        private String letters = "";
        /** where the word of each letter is */
        private final IntSeq from = new IntSeq(), to = new IntSeq();

        Clause(Text text, String s, int a, int b){
            this.text = text;
            this.s = s;
            String own = tight(s.substring(a, b));
            Kind who = gate(own);
            theirs = who == null && Ask.theirs.matcher(own).find();
            whole = own.matches(".*(?:[都全]|所有|一切|all|every).*");
            if(who != null) asks.add(new Ask(who));
            known = who != null || !theirs && Words.cut(this, a, b);
            if(who != null || !known) return;
            //"还有" only says something between two things or in a question, "呢" only right behind a thing
            if(letters.startsWith("A") && !has('Q')) remove(0);
            for(int i = letters.length() - 1; i >= 0; i--) if(letters.charAt(i) == 'e' && (i == 0 || "TS".indexOf(letters.charAt(i - 1)) < 0 || from.get(i) != to.get(i - 1) || letters.matches(".*[^TSNAeq].*"))) remove(i);
            if(!alone()) known = letters.equals("N") || letters.length() <= 40 && tile(0, new boolean[letters.length()]);
            else if(has('N') && (letters.startsWith("N") || perMinute)) read(Kind.MORE, 0, letters.length(), 0);
        }

        boolean has(char c){ return letters.indexOf(c) >= 0; }

        /** nothing but things */
        boolean alone(){ return bare.matcher(letters).matches(); }

        private void remove(int i){
            letters = letters.substring(0, i) + letters.substring(i + 1);
            from.removeIndex(i);
            to.removeIndex(i);
        }

        void word(char c, int a, int b){
            if(c == 'R' || c == 's'){
                perMinute = true;
                if(c == 's') times = 60f;
            }else if(c == 'U'){
                //"两条" are lines and not items, but somebody wants them
                if(letters.endsWith("N")) letters = letters.substring(0, letters.length() - 1) + "w";
            }else if(c != '_'){
                letters += c;
                from.add(a);
                to.add(b);
            }
        }

        /** Covers the letters from here on with shapes, one behind the other. */
        private boolean tile(int at, boolean[] dead){
            if(at == letters.length()) return true;
            if(dead[at]) return false;
            for(int e = letters.length(); e > at; e--) for(int i = 0; i < patterns.length; i++) for(Pattern p : patterns[i]){
                Matcher m = p.matcher(letters).region(at, e).useAnchoringBounds(false).useTransparentBounds(true);
                if(!m.matches()) continue;
                int had = asks.size;
                if(read((Kind)shapes[i][0], at, e, m.groupCount() > 0 ? m.start(1) : at) && tile(e, dead)) return true;
                asks.truncate(had);
            }
            dead[at] = true;
            return false;
        }

        /** The wishes of one shape; false when it does not go with the things in it. */
        private boolean read(@Nullable Kind kind, int a, int b, int first){
            String l = letters.substring(a, b);
            if(kind == null) return true;
            if(l.indexOf('T') < 0){
                asks.add(new Ask(kind));
                return true;
            }
            int used = -1;
            for(int i = first; i < b; i++) if(letters.charAt(i) == 'T'){
                Ask r = named(kind, i, l.indexOf('P') >= 0 || l.indexOf('p') >= 0);
                if(r == null) return false;
                //its number is before it, behind it or, as in "玻璃要500", at the end
                int n = i > a && i - 1 != used && letters.charAt(i - 1) == 'N' ? i - 1 : i + 1 < b && letters.charAt(i + 1) == 'N' ? i + 1 : letters.charAt(b - 1) == 'N' ? b - 1 : -1;
                if(n >= 0){
                    used = n;
                    r.amount = Words.value(s.substring(from.get(n), to.get(n))) * times;
                    //"两个硅厂" are factories, "来一个玻璃" is no single piece
                    if(!r.big() && (r.amount == 1 || r.amount < 50 && i + 1 < b && letters.charAt(i + 1) == 'S')) r.amount = 0;
                    r.perMinute = perMinute && r.amount > 0;
                }
                if(r.big() ? kind == Kind.MORE && l.matches(".*[Oe].*|N.*") || kind == Kind.ENOUGH && !l.matches(".*[MmE].*") : l.indexOf('p') >= 0) return false;
                asks.add(r);
            }
            return true;
        }

        private @Nullable Ask named(Kind kind, int i, boolean big){
            Ask r = new Ask(kind);
            Names.pick(r, s.substring(from.get(i), to.get(i)), big, text.old);
            r.words = text.typed(from.get(i), to.get(i));
            if(kind == Kind.MORE && r.big()) r.kind = Kind.PREPARE;
            return r.nothing() ? null : r;
        }

        /** the last wish for a thing */
        private @Nullable Ask last(){
            return asks.isEmpty() || asks.peek().nothing() ? null : asks.peek();
        }

        /** "缺玻璃，石墨，硅", "玻璃，石墨都不够", "多造点石墨，每分钟六百": what stands alone goes with its neighbour. */
        void lean(Seq<Clause> l, int i){
            Ask o = i > 0 ? l.get(i - 1).last() : null;
            if(letters.equals("N") && o != null && o.amount == 0){
                o.amount = Words.value(s.substring(from.get(0), to.get(0))) * times;
                o.perMinute = perMinute;
            }
            if(!alone() || asks.any()) return;
            for(int k = i + 1; o == null && k < l.size && (l.get(k).alone() || l.get(k).last() != null); k++) o = l.get(k).last();
            if(o == null) return;
            for(int k = 0; k < letters.length(); k++) if(letters.charAt(k) == 'T'){
                Ask r = named(o.kind, k, o.kind == Kind.PREPARE);
                if(r != null && r.big() == o.big()) asks.add(r);
            }
        }
    }

    /** Cuts a clause into words. */
    private static class Words{
        private static final ObjectMap<String, Character> letters = new ObjectMap<>();
        private static int longest;
        static{
            for(String l : vocabulary) for(String w : l.substring(1).split("\\|")){
                w = new Text(w).s;
                letters.put(w, l.charAt(0));
                longest = Math.max(longest, w.length());
            }
        }

        private final float[] cost;
        private final int[] next;
        private final char[] letter;

        private Words(int size){
            cost = new float[size + 1];
            next = new int[size];
            letter = new char[size];
        }

        /** Finds the fewest words that make up the clause, then reads them out; false when some of it is no word. */
        static boolean cut(Clause c, int a, int b){
            Names.load();
            String s = c.s;
            Words w = new Words(b);
            Matcher num = number.matcher(s), lvl = level.matcher(s);
            for(int i = b - 1; i >= a; i--){
                char f = s.charAt(i);
                int run = i + 1;
                boolean latin = latin(f), sign = f != '"' && !Character.isLetterOrDigit(f) && Character.getType(f) != Character.PRIVATE_USE;
                while(latin && run < b && latin(s.charAt(run))) run++;
                //a mark that says nothing, or a word that nobody knows
                w.cost[i] = Float.MAX_VALUE;
                w.put(i, run, f == '?' ? 'q' : sign ? '_' : '?', sign ? 0f : 100f);
                if(f == ' ' || latin && i > a && latin(s.charAt(i - 1))) continue;
                for(int e = i + 1; e <= b && e - i <= Math.max(longest, Names.longest); e++){
                    if(e < b && latin(s.charAt(e - 1)) && latin(s.charAt(e))) continue;
                    String k = s.substring(i, e);
                    Character l = letters.get(k);
                    if(l != null) w.put(i, e, l, l == 'S' ? 0.01f : 1f);
                    float n = Names.cost(k, latin && e == run);
                    if(n >= 0) w.put(i, e, 'T', 1f + n);
                }
                if(num.region(i, b).lookingAt()) w.put(i, num.end(), 'N', 1f);
                if(lvl.region(i, b).lookingAt()) w.put(i, lvl.end(), 'T', 1f);
            }
            for(int i = a, thing = -1, was = 0; i < b; i = w.next[i]){
                if(w.letter[i] == '?') return false;
                if(w.letter[i] != 'T') continue;
                //one letter for a longer name is none when it hangs on another name, "玻璃渣", but for a row of letters, "沙煤铅"
                if(w.next[i] == i + 1 && thing == i && i - was > 1 && Names.cost(s.substring(i, i + 1), false) > 0.1f) return false;
                was = i;
                thing = w.next[i];
            }
            for(int i = a; i < b; i = w.next[i]) c.word(w.letter[i], i, w.next[i]);
            return true;
        }

        private void put(int from, int to, char l, float more){
            if(cost[to] + more > cost[from] + 0.0001f) return;
            cost[from] = cost[to] + more;
            next[from] = to;
            letter[from] = l;
        }

        /** 500, 1.5k, 三百, 两千五, 一万二 */
        static float value(String w){
            Matcher m = number.matcher(w);
            if(m.matches() && m.group(1) != null) return Float.parseFloat(m.group(1)) * (m.group(2) == null ? 1 : switch(m.group(2)){ case "百" -> 100; case "k", "千" -> 1000; default -> 10000; });
            float sum = 0, digit = 0, last = 1;
            for(char c : w.toCharArray()){
                int d = "零一二三四五六七八九".indexOf(c == '两' ? '二' : c), u = "十百千万".indexOf(c);
                if(u < 0){
                    digit = d;
                    last = d == 0 ? 1 : last;
                }else{
                    last = (float)Math.pow(10, u + 1);
                    sum = u == 3 ? (sum + digit) * last : sum + Math.max(digit, 1) * last;
                    digit = 0;
                }
            }
            return sum + digit * (last >= 100 ? last / 10 : 1);
        }
    }

    /** What the game's things are called, in full and in short, from the game's own files. */
    static class Names{
        private static final String power = "power";
        /** Words that no name in the game's files leads to. */
        static final String[][] slang = {
            {power, "电", "电力", "电量", "电能", "供电", "发电", "power", "electricity", "energy"}, //power is no content and has no name there
            {"phase-fabric", "相位布", "相位物", "相织物"}, //its names in old versions, still heard
            {"surge-alloy", "浪涌合金"}, //the same
            {"pyratite", "硫", "硫磺"}, //"硫化物" is what players call sulfur
            {"plastanium", "塑料"}, //plastic
            {"cryofluid", "冷却液"}, //coolant, what it is used for
            {"blast-compound", "炸药"}, //what it is
            {"slag", "岩浆"}, //what it looks like
            {"graphite", "石磨"}, {"metaglass", "玻离", "波璃"}, //what an input method makes of the same sounds
            {"copper", "cu"}, {"lead", "pb"}, {"titanium", "ti"}, {"thorium", "th"}, {"silicon", "si"}, //chemical symbols, common in names of blueprints
            {"thorium-reactor", "钍堆"}, {"core-nucleus", "终代"}, {"core-foundation", "次代"}, //two letters are too few to tell a building by, see Shorts
        };

        /** @param cost 0 is the name itself, more is further from it. @param lang which file it is from, 0 simplified, 1 traditional */
        record Hit(Object thing, float cost, int lang){}

        static ObjectMap<String, Seq<Hit>> forms;
        static int longest;

        static synchronized void load(){
            if(forms != null) return;
            ObjectMap<String, Seq<Hit>> made = new ObjectMap<>();
            Seq<UnlockableContent> all = new Seq<>();
            all.addAll(content.items()).addAll(content.liquids()).addAll(content.units().select(u -> !u.internal && !u.hidden));
            all.addAll(content.blocks().select(b -> b.requirements.length > 0 && !Structs.contains(new BuildVisibility[]{BuildVisibility.hidden, BuildVisibility.debugOnly,
                BuildVisibility.editorOnly, BuildVisibility.worldProcessorOnly, BuildVisibility.sandboxOnly}, b.buildVisibility)));
            String[] files = {"bundle_zh_CN", "bundle_zh_TW", "bundle"};
            for(int lang = 0; lang < files.length; lang++){
                ObjectMap<String, String> file = new ObjectMap<>();
                try{
                    Fi f = Core.files.internal("bundles/" + files[lang] + ".properties");
                    if(f.exists()) PropertiesUtils.load(file, f.reader("UTF-8"));
                }catch(Throwable ignored){
                    //one language less
                }
                Shorts shorts = new Shorts(lang, made);
                for(UnlockableContent c : all){
                    String n = clean(file.get(c.getContentType().name() + "." + c.name + ".name", ""));
                    if(!n.isEmpty()) shorts.name(n, c);
                }
                shorts.weigh(file);
                //the ground that something is dug or pumped from is another name for it: "沙子"
                for(Block b : content.blocks()) if(b instanceof Floor f && !(b instanceof OreBlock)){
                    String n = clean(file.get("block." + b.name + ".name", ""));
                    if(!n.isEmpty() && (f.itemDrop != null || f.liquidDrop != null)) add(made, n, f.itemDrop != null ? f.itemDrop : f.liquidDrop, 0.1f, lang);
                }
            }
            for(UnlockableContent c : all){
                add(made, clean(c.name), c, 0f, 2);
                if(c.localizedName != null && !c.localizedName.startsWith("?")) add(made, clean(c.localizedName), c, 0f, 2);
                if(c.hasEmoji()) add(made, c.emoji(), c, 0f, 2);
            }
            for(String[] l : slang){
                Object thing = l[0].equals(power) ? power : all.find(c -> c.name.equals(l[0]));
                if(thing != null) for(int i = 1; i < l.length; i++) add(made, l[i], thing, 0.05f, 2);
            }
            for(String k : made.keys()) longest = Math.max(longest, k.length());
            forms = made;
        }

        private static String clean(String name){
            return new Text(name.replaceAll("[(（].*", "")).s.replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
        }

        private static void add(ObjectMap<String, Seq<Hit>> to, String form, Object thing, float cost, int lang){
            Seq<Hit> l = to.get(form, Seq::new);
            Hit old = l.find(h -> h.thing == thing);
            if(old != null && old.cost <= cost) return;
            l.remove(old);
            l.add(new Hit(thing, cost, lang));
        }

        /** Short forms of the names in one file, kept only when the game's own text does not use them for something else. */
        private static class Shorts{
            final int lang;
            final ObjectMap<String, Seq<Hit>> made, loose = new ObjectMap<>();
            /** the full names a short form is cut from, empty for one that leaves letters out in the middle */
            final ObjectMap<String, ObjectSet<String>> owners = new ObjectMap<>();
            final ObjectIntMap<String> seen = new ObjectIntMap<>(), named = new ObjectIntMap<>();

            Shorts(int lang, ObjectMap<String, Seq<Hit>> made){
                this.lang = lang;
                this.made = made;
            }

            private void add(String form, UnlockableContent c, float cost, @Nullable String owner){
                Names.add(loose, form, c, cost, lang);
                ObjectSet<String> o = owners.get(form, ObjectSet::new);
                if(owner != null) o.add(owner);
            }

            void name(String n, UnlockableContent c){
                Names.add(made, n, c, 0f, lang);
                boolean stuff = c instanceof Item || c instanceof Liquid;
                int len = n.length();
                if(latin(n.charAt(0)) && lang == 2){
                    for(int i = n.indexOf(' '); i > 0; i = n.indexOf(' ', i + 1)){
                        if(len - i > 4) add(n.substring(i + 1), c, 0.2f, n);
                        if(i >= 4) add(n.substring(0, i), c, 0.3f, n);
                    }
                    if(stuff && n.indexOf(' ') < 0){
                        for(int i = 4; i < len; i++) add(n.substring(0, i), c, 0.4f, n);
                        for(int i = 1; len - i >= 5; i++) add(n.substring(i), c, 0.4f, n);
                    }
                    return;
                }
                for(int a = 0; a < len; a++) for(int b = a + 1; b <= len; b++){
                    boolean head = a == 0, tail = b == len;
                    String w = n.substring(a, b);
                    //a verb is often the front of a building's name: "维修", "发射"
                    if(head && tail || !w.equals(w.trim()) || !stuff && (!tail && (!head || b < 3) || b - a == 1) || b - a == 1 && !head && !tail) continue;
                    add(w, c, tail ? 0.2f : head ? 0.3f : 0.5f, n);
                }
                if(len <= 12) pick(n, c, 1, n.substring(0, 1), false, stuff ? 2 : 3);
            }

            /** letters picked in order from the first one on: "爆混", "冲击堆" */
            private void pick(String n, UnlockableContent c, int at, String form, boolean gap, int least){
                if(gap && form.length() >= least) add(form, c, form.charAt(form.length() - 1) == n.charAt(n.length() - 1) ? 0.25f : 0.6f, null);
                if(form.length() < 4) for(int i = at; i < n.length(); i++) pick(n, c, i + 1, form + n.charAt(i), gap || i > at, least);
            }

            /** Counts what the short forms stand for in the game's text about its things: in a name, or alone. */
            void weigh(ObjectMap<String, String> file){
                int most = 0;
                for(var e : owners){
                    seen.put(e.key, 0);
                    for(String o : e.value) seen.put(o, 0);
                }
                for(String k : seen.keys()) most = Math.max(most, k.length());
                for(var f : file){
                    if(!f.key.matches("(?:item|liquid|unit|block)\\..*")) continue;
                    String t = lang == 2 ? clean(f.value) : new Text(f.value).s;
                    boolean name = f.key.endsWith(".name");
                    for(int a = 0; a < t.length(); a++) if(lang < 2 || a == 0 || t.charAt(a - 1) == ' '){
                        for(int b = a + 1; b <= t.length() && b - a <= most; b++) if(lang < 2 || b == t.length() || t.charAt(b) == ' '){
                            String w = t.substring(a, b);
                            if(!seen.containsKey(w)) continue;
                            seen.increment(w);
                            if(name) named.increment(w);
                        }
                    }
                }
                for(var e : loose){
                    boolean one = e.key.length() == 1;
                    int all = seen.get(e.key), own = one ? 0 : named.get(e.key);
                    for(String o : owners.get(e.key)) own += seen.get(o) - (one ? 0 : named.get(o));
                    if(one ? own >= all * 0.7f : own * 2 >= all || all - own <= 2) for(Hit h : e.value) Names.add(made, e.key, h.thing, h.cost, lang);
                }
            }
        }

        private static @Nullable Seq<Hit> find(String form){
            Seq<Hit> l = forms.get(form);
            return l != null || !form.endsWith("s") || !latin(form.charAt(0)) ? l : forms.get(form.substring(0, form.length() - 1));
        }

        /** a material with one wrong letter: "silicone", "titanum" */
        private static @Nullable Item near(String form){
            return form.length() < 6 ? null : content.items().find(i -> Math.abs(i.name.length() - form.length()) < 2 && i.name.length() > 5 && Strings.levenshtein(i.name, form) == 1);
        }

        /** How far a word is from the name of something, negative when it is none. */
        static float cost(String form, boolean wholeWord){
            Seq<Hit> l = find(form);
            if(l == null) return wholeWord && near(form) != null ? 0.7f : -1f;
            float best = 9f;
            for(int i = 0; i < l.size; i++) best = Math.min(best, l.get(i).cost);
            return best;
        }

        /** Fills in what the word names: the closest, and of equally close ones materials first, or units and buildings first when it is about getting ready. */
        static void pick(Ask r, String form, boolean big, boolean old){
            Matcher m = level.matcher(form);
            if(m.matches()){
                String d = m.group(1) != null ? m.group(1) : m.group(2);
                r.tier = "一二三四五".contains(d) ? "一二三四五".indexOf(d) + 1 : Integer.parseInt(d);
                return;
            }
            Seq<Hit> l = find(form);
            if(l == null){
                r.item = near(form);
                return;
            }
            Planet here = state == null ? null : state.getPlanet();
            Seq<Object> best = new Seq<>();
            float least = 9f;
            for(Hit h : l){
                //a short word is only taken for something that this planet has
                if(h.cost > 0.1f && h.thing instanceof UnlockableContent c && !c.isOnPlanet(here)) continue;
                boolean unit = h.thing instanceof UnitType || h.thing instanceof Block;
                float v = h.cost + (h.lang == (old ? 0 : 1) ? 0.01f : 0f) + (unit == big ? 0f : 0.02f) + (h.thing instanceof Item || unit ? 0f : 0.01f);
                if(v < least - 0.005f) best.clear();
                if(v < least + 0.005f) best.add(h.thing);
                least = Math.min(least, v);
            }
            if(best.size > 6) return;
            if(best.size > 1) for(Object o : best) r.maybe.add((UnlockableContent)o);
            else if(best.any()){
                Object o = best.first();
                if(o instanceof Item i) r.item = i;
                else if(o instanceof Liquid i) r.liquid = i;
                else if(o instanceof UnitType i) r.unit = i;
                else if(o instanceof Block i) r.block = i;
                else r.power = true;
            }
        }
    }
}
