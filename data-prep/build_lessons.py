#!/usr/bin/env python3
"""
Builds the offline HSK 3.0 Levels 1-9 thematic lesson curriculum (`lessons-1-9.json`)
covering 100% of the 11,000 vocabulary entries from `hsk-vocab-1-9.json` across 386 lessons
(15 Level 1, 10 Level 2, 25 Level 3, 40 Level 4, 64 Level 5, 72 Level 6, 160 Level 7-9)
with authored grammar notes and learning objectives.
"""

import gzip
import json
import re
from collections import defaultdict
from pathlib import Path

DATA_DIR = Path(__file__).resolve().parent.parent / "src" / "main" / "resources" / "data"
VOCAB_PATH = DATA_DIR / "hsk-vocab-1-9.json"
PHRASES_PATH = DATA_DIR / "example-phrases.json.gz"
OUT_PATH = DATA_DIR / "lessons-1-9.json"


def g(title: str, pattern: str, explanation: str, examples: list[tuple[str, str, str]]) -> dict:
    return {
        "title": title,
        "pattern": pattern,
        "explanation": explanation,
        "examples": [{"chinese": c, "pinyin": p, "english": e} for c, p, e in examples],
    }


L1_SPECS = [
    (
        "hsk1-01-greetings",
        "Greetings, Pronouns & Introductions",
        "Introduce yourself politely, use singular and plural pronouns, and exchange everyday greetings.",
        [
            "Address people politely using 你, 您, and plural suffix 们.",
            "Introduce your name with 叫 and 名字, and respond to thanks and apologies.",
        ],
        [
            g(
                "Asking and Stating Names with 叫",
                "Subject + 叫 + Name",
                "Use 叫 (jiào) to state or ask someone's given or full name.",
                [
                    ("你叫什么名字？", "Nǐ jiào shén me míng zi?", "What is your name?"),
                    ("我叫王明。", "Wǒ jiào Wáng Míng.", "My name is Wang Ming."),
                ],
            ),
            g(
                "Plural Pronouns with 们",
                "我 / 你 / 他 + 们",
                "Attach 们 (men) to singular personal pronouns to form plural pronouns.",
                [
                    ("我们认识他们。", "Wǒ men rèn shi tā men.", "We know them."),
                ],
            ),
        ],
        ["你好", "我", "我们", "你", "你们", "您", "他", "她", "它", "他们", "她们", "它们", "大家", "们", "叫", "名字", "认识", "谢谢", "不客气", "对不起", "没关系", "没事", "再见", "喂"],
    ),
    (
        "hsk1-02-numbers-measure",
        "Numbers, Counting & Measure Words",
        "Count from zero to thousands, form ordinal numbers, and pair nouns with core measure words.",
        [
            "Count cardinal numbers 0–1000 and distinguish 二 vs. 两 before measure words.",
            "Form ordinals with 第 and count items using 个, 本, 口, 块, 件, 只.",
        ],
        [
            g(
                "Counting Nouns with Measure Words",
                "Number + Measure Word + Noun",
                "Mandarin nouns require a measure word when counted. 个 is the general measure word, 本 is for books, and 只 is for small animals.",
                [
                    ("三本书", "sān běn shū", "three books"),
                    ("两只小猫", "liǎng zhī xiǎo māo", "two kittens"),
                ],
            ),
            g(
                "Ordinal Numbers with 第",
                "第 + Number (+ Measure Word + Noun)",
                "Prefix 第 (dì) before a number to express order (first, second, third).",
                [
                    ("第一个人", "dì yī gè rén", "the first person"),
                ],
            ),
        ],
        ["零", "一", "二", "两", "三", "四", "五", "六", "七", "八", "九", "十", "百", "千", "一半", "半", "第", "个", "本", "口", "块", "件", "只", "几", "多少", "岁"],
    ),
    (
        "hsk1-03-family-people",
        "Family & People",
        "Talk about family members, friends, and polite titles for men, women, and children.",
        [
            "Name immediate family members and describe how many people are in your family.",
            "Distinguish 男/女 compounds and polite titles like 先生 and 女士.",
        ],
        [
            g(
                "Asking Family Size with 几口人",
                "家 + 有 + 几 + 口 + 人？",
                "Use measure word 口 (kǒu) when talking about the number of people in a household.",
                [
                    ("你家有几口人？", "Nǐ jiā yǒu jǐ kǒu rén?", "How many people are in your family?"),
                    ("我家有四口人。", "Wǒ jiā yǒu sì kǒu rén.", "There are four people in my family."),
                ],
            ),
        ],
        ["家", "家人", "爸爸", "妈妈", "哥哥", "姐姐", "弟弟", "妹妹", "儿子", "女儿", "孩子", "小朋友", "人", "男", "女", "男朋友", "女朋友", "朋友", "先生", "女士"],
    ),
    (
        "hsk1-04-time-dates",
        "Time, Calendar & Dates",
        "Tell the time of day, name days of the week and months, and place events in past, present, or future.",
        [
            "State dates in Year–Month–Day order and ask the day of the week.",
            "Place time expressions before or right after the subject.",
        ],
        [
            g(
                "Date Order: Big-to-Small",
                "Year 年 + Month 月 + Day 日/号",
                "Chinese dates always move from largest unit to smallest unit.",
                [
                    ("今天是五月十号。", "Jīn tiān shì wǔ yuè shí hào.", "Today is May 10th."),
                ],
            ),
            g(
                "Telling Time with 点 and 分",
                "Hour 点 + (Minute 分 / 半)",
                "Use 点 (diǎn) for o'clock, 分 (fēn) for minutes, and 半 (bàn) for half past.",
                [
                    ("现在八点半。", "Xiàn zài bā diǎn bàn.", "It is 8:30 now."),
                ],
            ),
        ],
        ["年", "今年", "明年", "去年", "月", "日", "号", "星期", "星期日", "星期天", "今天", "明天", "昨天", "早", "早上", "上午", "中午", "下午", "晚", "晚上", "点", "分", "分钟", "小时", "现在", "时候", "时间"],
    ),
    (
        "hsk1-05-food-drink",
        "Food, Drink & Meals",
        "Order common Chinese dishes and drinks, talk about daily meals, and describe taste.",
        [
            "Name breakfast, lunch, dinner, and staple foods like rice, noodles, and dumplings.",
            "Describe delicious food with 好吃.",
        ],
        [
            g(
                "Meals and Verb-Object Compounds",
                "吃早饭 / 吃午饭 / 吃晚饭 / 做饭",
                "Action verbs like 吃 (eat) and 做 (make) combine directly with meal nouns.",
                [
                    ("我早上七点吃早饭。", "Wǒ zǎo shang qī diǎn chī zǎo fàn.", "I eat breakfast at 7 a.m."),
                ],
            ),
        ],
        ["吃", "喝", "饭", "早饭", "午饭", "晚饭", "做饭", "米饭", "包子", "饺子", "面包", "面条儿", "鸡蛋", "菜", "水果", "苹果", "水", "茶", "牛奶", "好吃"],
    ),
    (
        "hsk1-06-school-study",
        "School, Study & Language",
        "Discuss studying Mandarin, classrooms, teachers, and school levels from primary school to university.",
        [
            "Use study verbs (学, 学习, 读, 写, 听, 说, 问) in daily sentences.",
            "Refer to language skills (汉语, 中文, 汉字) and school stages.",
        ],
        [
            g(
                "Separable Study Verbs",
                "上课 / 下课 / 读书 / 说话",
                "Many two-character activities are Verb + Object pairs that do not take another direct object.",
                [
                    ("我们八点上课。", "Wǒ men bā diǎn shàng kè.", "Our class starts at 8 o'clock."),
                    ("请不要说话。", "Qǐng bú yào shuō huà.", "Please do not talk."),
                ],
            ),
        ],
        ["学", "学习", "学校", "小学", "小学生", "中学", "中学生", "大学", "大学生", "学生", "老师", "同学", "课", "上课", "下课", "上学", "汉语", "汉字", "中文", "字", "书", "读", "读书", "写", "听", "说", "说话", "问", "问题"],
    ),
    (
        "hsk1-07-work-places",
        "Work, Places & Location",
        "Locate people and buildings using 在 and talk about workplaces, shops, and daily destinations.",
        [
            "State where someone is or works using 在 + Place.",
            "Identify common city places such as Supermarket, Bookstore, Hospital, and Cinema.",
        ],
        [
            g(
                "Expressing Location with 在",
                "Subject + 在 + Place (+ Verb)",
                "在 (zài) indicates location both as a main verb ('to be at') and before an action.",
                [
                    ("他在医院工作。", "Tā zài yī yuàn gōng zuò.", "He works at the hospital."),
                ],
            ),
        ],
        ["工作", "上班", "下班", "公司", "商店", "店", "超市", "书店", "饭店", "电影院", "医院", "房间", "住", "在", "国", "中国"],
    ),
    (
        "hsk1-08-transport-travel",
        "Transport, Movement & Travel",
        "Express coming, going, arriving, and riding vehicles such as taxis, trains, and planes.",
        [
            "Use 去 (go), 来 (come), 回 (return), and 到 (arrive) with destinations.",
            "Use 坐 (sit/ride) and 开 (drive) with vehicles.",
        ],
        [
            g(
                "Riding vs. Driving with 坐 and 开",
                "坐 + 火车/飞机/出租车 vs. 开车",
                "Use 坐 (zuò) when taking public transport or flying, and 开 (kāi) when driving.",
                [
                    ("我坐火车去北京。", "Wǒ zuò huǒ chē qù Běi jīng.", "I take the train to Beijing."),
                ],
            ),
        ],
        ["去", "来", "回", "到", "坐", "开", "开车", "车", "出租车", "火车", "飞机", "走"],
    ),
    (
        "hsk1-09-home-tech",
        "Home Objects, Media & Tech",
        "Name furniture, clothes, cups, and everyday electronics like phones, computers, and TV.",
        [
            "Describe common household items and clothing with 穿.",
            "Talk about calling someone (打电话), watching movies, and singing.",
        ],
        [
            g(
                "Making Calls with 打电话",
                "给 + Person + 打电话",
                "Combine 给 (to/for) before 打电话 to say who you are calling.",
                [
                    ("我给妈妈打电话。", "Wǒ gěi mā ma dǎ diàn huà.", "I call Mom."),
                ],
            ),
        ],
        ["东西", "桌子", "椅子", "杯子", "衣服", "穿", "电脑", "电视", "电影", "手机", "电话", "打电话", "歌", "唱"],
    ),
    (
        "hsk1-10-shopping-adjectives",
        "Shopping, Money & Descriptions",
        "Ask prices, buy and sell items, and describe things with core adjectives.",
        [
            "Ask 'how much' with 多少钱 and state prices in 元 or 块.",
            "Link subjects to adjectives using 很 (not 是!).",
        ],
        [
            g(
                "Adjective Predicates with 很",
                "Subject + 很 + Adjective",
                "In Mandarin, adjectives usually take 很 (hěn) rather than 是 when serving as the predicate.",
                [
                    ("这件衣服很漂亮。", "Zhè jiàn yī fu hěn piào liang.", "This piece of clothing is pretty."),
                    ("苹果不贵，很便宜。", "Píng guǒ bú guì, hěn pián yi.", "Apples are not expensive; they are cheap."),
                ],
            ),
        ],
        ["买", "卖", "钱", "元", "贵", "便宜", "大", "小", "多", "少", "新", "好", "好看", "好听", "好玩儿", "漂亮", "高兴", "忙"],
    ),
    (
        "hsk1-11-weather-animals",
        "Weather, Nature & Animals",
        "Describe weather conditions like hot, cold, rain, and snow, and name common pets.",
        [
            "Use 天气 with temperature and precipitation words.",
            "Distinguish noun 雨/雪 from verb-object 下雨.",
        ],
        [
            g(
                "Talking About Rain and Weather",
                "今天下雨了 / 今天很冷",
                "Precipitation uses 下 (xià) + 雨/雪 as a verb phrase, while 天气 takes adjective predicates.",
                [
                    ("今天天气很热。", "Jīn tiān tiān qì hěn rè.", "Today's weather is hot."),
                    ("明天会下雨吗？", "Míng tiān huì xià yǔ ma?", "Will it rain tomorrow?"),
                ],
            ),
        ],
        ["天", "白天", "天气", "热", "冷", "雨", "下雨", "雪", "狗", "猫"],
    ),
    (
        "hsk1-12-health-routine",
        "Health, Routine & Preferences",
        "Talk about waking up, sleeping, resting, seeing a doctor, and expressing likes and wishes.",
        [
            "Describe daily rest routines (起床, 睡觉, 休息) and illness (生病, 看病).",
            "Express likes and desires with 喜欢, 爱, 想.",
        ],
        [
            g(
                "Expressing Desires with 想",
                "想 + Verb / Noun",
                "Use 想 (xiǎng) before a verb for 'want to / would like to' or 'think/miss'.",
                [
                    ("我想休息一下。", "Wǒ xiǎng xiū xi yí xià.", "I want to rest for a bit."),
                ],
            ),
        ],
        ["起床", "睡", "睡觉", "休息", "病", "生病", "看病", "医生", "爱", "喜欢", "想", "玩"],
    ),
    (
        "hsk1-13-directions-questions",
        "Demonstratives, Questions & Spatial Words",
        "Point to objects and places (这/那), ask core question words (谁/什么/哪儿/怎么), and use spatial nouns.",
        [
            "Contrast 这 (this/here), 那 (that/there), and 哪 (which/where).",
            "Place question words in the exact position of the answer.",
        ],
        [
            g(
                "In-Situ Question Words",
                "谁 / 什么 / 哪儿 / 怎么 / 怎么样",
                "Mandarin question words stay in the same word order position as the answer rather than moving to the front.",
                [
                    ("你在哪儿学习？", "Nǐ zài nǎr xué xí?", "Where do you study?"),
                    ("这本书怎么样？", "Zhè běn shū zěn me yàng?", "How is this book?"),
                ],
            ),
        ],
        ["这", "这个", "这边", "这里", "这儿", "这些", "那", "那个", "那边", "那里", "那儿", "那些", "哪", "哪个", "哪里", "哪儿", "哪些", "谁", "什么", "怎么", "怎么样", "上", "下", "前", "后", "里", "外", "外边", "边"],
    ),
    (
        "hsk1-14-actions-modals",
        "Core Verbs, Modals & Perception",
        "Master foundational verbs (是, 有, 做, 给, 找, 看, 听) and modal verbs (会, 能, 可以, 要).",
        [
            "Use 是 for noun identity and 有/没有 for possession.",
            "Distinguish learned ability (会) from physical ability/permission (能, 可以).",
        ],
        [
            g(
                "Possession & Negation with 有 / 没有",
                "Subject + 有 / 没有 + Object",
                "Always negate 有 (yǒu) with 没 (méi), never 不.",
                [
                    ("我有电脑，我没有车。", "Wǒ yǒu diàn nǎo, wǒ méi yǒu chē.", "I have a computer; I don't have a car."),
                ],
            ),
            g(
                "Result Complements 看见 & 听见",
                "看 + 见 / 听 + 见",
                "Adding 见 (jiàn) turns 'look/listen' into 'successfully see/hear'.",
                [
                    ("我看见他了。", "Wǒ kàn jiàn tā le.", "I saw him."),
                ],
            ),
        ],
        ["是", "有", "没有", "做", "给", "找", "看", "看见", "见", "听见", "知道", "觉得", "会", "能", "可以", "要", "不要", "请", "请问"],
    ),
    (
        "hsk1-15-adverbs-particles",
        "Adverbs, Particles & Essential Connectors",
        "Build natural sentences with degree adverbs, aspect particle 了, possessive 的, and sentence-final particles.",
        [
            "Form yes/no questions with 吗 and follow-up questions with 呢.",
            "Soften actions with 一下 / 一点儿 and express ongoing actions with 正在.",
        ],
        [
            g(
                "Possession & Modification with 的",
                "Modifier + 的 + Noun",
                "Place 的 (de) between a possessor or descriptive phrase and a noun.",
                [
                    ("这是我的中文书。", "Zhè shì wǒ de Zhōng wén shū.", "This is my Chinese book."),
                ],
            ),
            g(
                "Completion & Change of State with 了",
                "Verb + 了 / Sentence + 了",
                "了 (le) marks completed actions or a new situation.",
                [
                    ("现在下雨了。", "Xiàn zài xià yǔ le.", "It is raining now."),
                ],
            ),
        ],
        ["不", "很", "太", "非常", "真", "都", "也", "还", "再", "正在", "和", "的", "了", "吗", "呢", "吧", "对", "一下", "一点儿", "有点儿", "一些", "有些", "有的", "些", "事", "只"],
    ),
]


L2_SPECS = [
    (
        "hsk2-01-communication-feelings",
        "Everyday Communication & Feelings",
        "Apologize, ask why, express hopes, forgetfulness, understanding, and emotional reactions.",
        [
            "Ask reasons with 为什么 and give polite excuses with 不好意思.",
            "Use 记得, 忘, 懂, 希望, and 觉得/意思 in conversation.",
        ],
        [
            g(
                "Asking Why with 为什么",
                "Subject + 为什么 + Verb Phrase？",
                "Place 为什么 (why) right after the subject or at the start of the sentence.",
                [
                    ("你为什么笑？", "Nǐ wèi shén me xiào?", "Why are you laughing?"),
                ],
            ),
        ],
        ["啊", "不好意思", "不错", "错", "别", "告诉", "介绍", "帮", "帮忙", "懂", "记得", "忘", "希望", "快乐", "笑", "累", "舒服", "意思", "有意思", "没意思", "为什么"],
    ),
    (
        "hsk2-02-colors-comparisons",
        "Colours, Descriptions & Comparisons",
        "Compare people and objects with 比, use superlative 最, and describe height, speed, and colours.",
        [
            "Form A 比 B + Adjective comparisons cleanly.",
            "Describe colours, height (高/个子), speed (快/慢), and distance (远/近).",
        ],
        [
            g(
                "Comparing Two Items with 比",
                "A + 比 + B + Adjective (+ 一点儿 / 得多)",
                "Use 比 (bǐ) to state that A has more of an adjective quality than B.",
                [
                    ("今天比昨天冷。", "Jīn tiān bǐ zuó tiān lěng.", "Today is colder than yesterday."),
                ],
            ),
        ],
        ["颜色", "白色", "黑色", "红色", "绿色", "比", "最", "高", "长", "个子", "快", "慢", "近", "远", "坏", "可能"],
    ),
    (
        "hsk2-03-family-people",
        "Extended Family, Childhood & Names",
        "Talk about grandparents, spouses, children, surnames, and childhood memories.",
        [
            "Ask someone's surname politely using 姓 and full name with 姓名.",
            "Refer to elders (爷爷, 奶奶), spouses (丈夫, 妻子), and childhood (小时候).",
        ],
        [
            g(
                "Asking Surnames with 姓",
                "您贵姓？ / 我姓 + Surname",
                "姓 (xìng) works both as a noun and as a verb meaning 'to be surnamed'.",
                [
                    ("我爷爷姓王。", "Wǒ yé ye xìng Wáng.", "My grandfather's surname is Wang."),
                ],
            ),
        ],
        ["爷爷", "奶奶", "丈夫", "妻子", "男孩儿", "女孩儿", "小孩儿", "小时候", "生日", "姓", "姓名", "名", "自己", "位"],
    ),
    (
        "hsk2-04-travel-directions",
        "Travel, Transit & Spatial Orientation",
        "Navigate airports, train stations, subways, buses, and give left/right/front/back directions.",
        [
            "Use 离 (distance from) and 往 (toward) to describe routes and locations.",
            "Buy tickets (票, 机票, 门票) and talk about hotels and travel.",
        ],
        [
            g(
                "Expressing Distance with 离",
                "A + 离 + B + 很远 / 很近",
                "Use 离 (lí) to measure spatial distance between two places.",
                [
                    ("机场离这儿很远。", "Jī chǎng lí zhèr hěn yuǎn.", "The airport is far from here."),
                ],
            ),
        ],
        ["机场", "机票", "火车", "车站", "地铁", "公交车", "打车", "票", "门票", "酒店", "旅游", "路", "路上", "离", "往", "旁边", "前面", "后面", "里面", "外面", "上面", "下面", "左", "左边", "右", "右边"],
    ),
    (
        "hsk2-05-food-dining",
        "Dining Out, Tea, Coffee & Groceries",
        "Order drinks and dishes at restaurants, distinguish teas, and talk about meat and fish.",
        [
            "Order food and drinks using 点 (to order) in restaurants.",
            "Name popular beverages such as 红茶, 绿茶, 奶茶, 咖啡.",
        ],
        [
            g(
                "Ordering at a Restaurant with 点",
                "点 + 菜 / 茶 / 咖啡",
                "In HSK 2, 点 expands from 'o'clock' to mean 'to order' food or beverages.",
                [
                    ("我在饭馆点了鱼和红茶。", "Wǒ zài fàn guǎn diǎn le yú hé hóng chá.", "I ordered fish and black tea at the restaurant."),
                ],
            ),
        ],
        ["饭馆", "点", "咖啡", "红茶", "绿茶", "奶茶", "肉", "鱼"],
    ),
    (
        "hsk2-06-school-hobbies",
        "School Life, Exams & Hobbies",
        "Discuss classes, teachers, exams, sports, dancing, painting, and hobbies.",
        [
            "Talk about preparing for exams (准备考试) and school subjects.",
            "Discuss hobbies (爱好) including basketball, soccer, swimming, running, and painting.",
        ],
        [
            g(
                "Verbs Taking Sport & Hobby Objects",
                "踢足球 / 打篮球 / 跑步 / 游泳 / 跳舞",
                "Different sports pair with specific verbs: 踢 (kick) for soccer, 打 (hit) for basketball.",
                [
                    ("他每天下午踢足球。", "Tā měi tiān xià wǔ tī zú qiú.", "He plays soccer every afternoon."),
                ],
            ),
        ],
        ["班", "高中的" if False else "高中", "教室", "教", "开学", "考", "考试", "题", "词", "笔", "本子", "书包", "爱好", "画", "运动", "篮球", "足球", "球", "踢", "跑", "跑步", "游", "游泳", "跳舞", "准备"],
    ),
    (
        "hsk2-07-home-shopping",
        "Home, Shopping & Everyday Items",
        "Shop at malls, describe clothes and bags, talk about doors, floors, rooms, and going online.",
        [
            "Use measure words 条 (for trousers/long items), 件, and 间 (for rooms).",
            "Distinguish the two HSK 2 homographs for 花 (huā: spend vs. flower).",
        ],
        [
            g(
                "Spending Time or Money with 花",
                "花 + Time/Money + (在...) + Verb",
                "花 (huā) as a verb means 'to spend' money or time; as a noun it means 'flower'.",
                [
                    ("我花了一百块钱买裤子。", "Wǒ huā le yì bǎi kuài qián mǎi kù zi.", "I spent 100 yuan buying trousers."),
                ],
            ),
        ],
        ["商场", "楼", "门", "门口", "床", "间", "包", "裤子", "手表", "条", "上网", "网上", "洗", "洗手间", "花#57", "花#58", "送", "拿", "打开", "打", "万", "周"],
    ),
    (
        "hsk2-08-health-weather-nature",
        "Body, Health, Weather & Nature",
        "Describe aches, taking medicine, body parts, sunny or cloudy skies, and animals.",
        [
            "Express pain using Body Part + 疼 and talk about going to a pharmacy (药店).",
            "Describe clear (晴) and cloudy (阴) weather.",
        ],
        [
            g(
                "Describing Body Pain",
                "Body Part + 疼 / 很疼",
                "Place the hurting body part before 疼 (téng) to express aches.",
                [
                    ("我今天头很疼，要去买药。", "Wǒ jīn tiān tóu hěn téng, yào qù mǎi yào.", "My head hurts a lot today; I need to buy medicine."),
                ],
            ),
        ],
        ["身体", "手", "头", "眼睛", "疼", "药", "药店", "晴", "阴", "鸟", "飞"],
    ),
    (
        "hsk2-09-directional-complements",
        "Movement & Directional Complements",
        "Combine motion verbs (出, 进, 回, 上, 下, 过, 起) with 来 and 去 to show direction relative to the speaker.",
        [
            "Use Verb + 来 when movement approaches the speaker and Verb + 去 when moving away.",
            "Understand result complement 完 (finish) and inceptive 起来.",
        ],
        [
            g(
                "Simple Directional Complements: Verb + 来 / 去",
                "进 / 出 / 上 / 下 / 回 / 过 + 来 / 去",
                "Attach 来 (toward speaker) or 去 (away from speaker) after movement verbs.",
                [
                    ("请进来坐！", "Qǐng jìn lái zuò!", "Please come in and sit down!"),
                    ("他下楼去了。", "Tā xià lóu qù le.", "He went downstairs."),
                ],
            ),
        ],
        ["出", "出国", "出来", "出门", "出去", "进", "进来", "进去", "回来", "回去", "上来", "上去", "下来", "下去", "过来", "过去", "起来", "动", "完", "走", "走路", "站", "让", "跟"],
    ),
    (
        "hsk2-10-connectors-aspect",
        "Connectors, Aspect Particles & Manner",
        "Link clauses with 因为…所以 and 虽然…但是, express past experience with 过, ongoing state with 着, and manner with 得/地.",
        [
            "Form cause/concession sentences using 因为…所以 and 虽然…但是.",
            "Distinguish experiential 过 (guo), continuous 着 (zhe), and adverbial/complement 得/地.",
        ],
        [
            g(
                "Past Experience with 过 & Concession with 虽然…但是",
                "Verb + 过 / 虽然…, 但是…",
                "Use 过 after a verb for past life experience; pair 虽然 (although) with 但是 (but).",
                [
                    ("虽然我去过中国，但是我还想再去。", "Suī rán wǒ qù guo Zhōng guó, dàn shì wǒ hái xiǎng zài qù.", "Although I have been to China, I still want to go again."),
                ],
            ),
            g(
                "Degree Complements with 得 & Adverbial 地",
                "Verb + 得 + Adj / Adj + 地 + Verb",
                "得 (de) introduces how well an action is performed; 地 (de) turns an adjective into an adverb before a verb.",
                [
                    ("他跑得很快。", "Tā pǎo de hěn kuài.", "He runs very fast."),
                ],
            ),
        ],
        ["但", "但是", "虽然", "所以", "因为", "还是", "从", "从小", "经常", "有时", "已经", "一会儿", "快要", "就", "一起", "每", "次", "时", "事情", "得", "地", "着", "过#47", "过#48", "过年", "正", "那么", "那样", "这么", "这样", "等"],
    ),
]


# Level 3 thematic buckets: 25 coherent topics covering all 500 L3 entries.
L3_SPECS = [
    ("hsk3-01-people-community", "Relationships, Neighbors & Community",
     "Describe family relatives, neighbors, colleagues, guests, and social etiquette.",
     ["Refer to relatives (阿姨, 叔叔, 姐妹, 夫妻) and community roles (邻居, 同事, 经理, 客人).", "Talk about visiting, welcoming, and hosting guests."],
     [g("Expressing Relationships with 和 / 跟 / 对", "A + 跟/和 + B + 关系很好", "Use 关系 (relationship) and 照顾 (care for) to describe social bonds.", [("我和邻居的关系很好。", "Wǒ hé lín jū de guān xì hěn hǎo.", "My relationship with my neighbor is very good.")])],
     ["阿姨", "爱人", "夫妻", "叔叔", "姐妹", "邻居", "同事", "客人", "男人", "女人", "男生", "女生", "大人", "老人", "名人", "经理", "司机", "员", "欢迎", "结婚", "做客", "请客"]),

    ("hsk3-02-school-academic", "School, Exams & Study Habits",
     "Talk about classes, textbooks, dictionaries, grades, reviewing, and studying abroad.",
     ["Discuss academic life using 学期, 年级, 成绩, 复习, 练习, 作业.", "Use 词典, 字典, 课本, 笔记, and 图书馆."],
     [g("Preparing & Reviewing with 复习 and 练习", "复习 + 课文 / 练习 + 写汉字", "复习 (review) targets learned material while 练习 (practice) builds skill.", [("考试前我们要认真复习课文。", "Kǎo shì qián wǒ men yào rèn zhēn fù xí kè wén.", "Before the exam we need to carefully review the text.")])],
     ["班级", "初中", "年级", "学期", "校园", "校长", "图书馆", "黑板", "课本", "课文", "词典", "字典", "笔记", "笔记本", "铅笔", "成绩", "复习", "练习", "练", "作业", "留学", "留学生", "请假", "放学", "放假"]),

    ("hsk3-03-office-work", "Office, Meetings & Career",
     "Handle workplace meetings, emails, plans, problems, and solutions.",
     ["Describe office routines (办公室, 会议, 开会, 加班/工作).", "Discuss methods and results (办法, 方法, 解决, 完成)."],
     [g("Handling Tasks with 办 / 办法 / 解决", "想办法 + 解决 + 问题", "办法 refers to a practical way out; 解决 means to resolve a problem.", [("我们一定要想办法解决这个问题。", "Wǒ men yí dìng yào xiǎng bàn fǎ jiě jué zhè gè wèn tí.", "We must find a way to solve this problem.")])],
     ["办公室", "工作日", "会议", "开会", "办", "办法", "方法", "安排" if False else "打算", "计划" if False else "决定", "解决", "完成", "服务", "休假", "请" if False else "要求", "重要", "主要", "简单", "难题"]),

    ("hsk3-04-travel-transit", "Travel, Trains, Flights & Luggage",
     "Navigate passports, tickets, high-speed rail, flights, delays, and hotels.",
     ["Use transport verbs like 出发, 起飞, 检票, 晚点, 骑, 乘/坐.", "Manage travel items (护照, 行李, 箱子, 宾馆, 地图)."],
     [g("Measure Word 辆 for Vehicles", "一 + 辆 + 汽车 / 自行车", "Use 辆 (liàng) when counting cars, buses, and bicycles.", [("我买了一辆新自行车。", "Wǒ mǎi le yí liàng xīn zì xíng chē.", "I bought a new bicycle.")])],
     ["宾馆", "出发", "起飞", "高铁", "汽车", "自行车", "船", "辆", "检票", "晚点", "护照", "行李", "箱子", "地图", "游客", "离开", "经过", "红绿灯", "马路", "路口", "路边", "街"]),

    ("hsk3-05-city-compass", "Cities, Compass & Directions",
     "Give cardinal directions (East, South, West, North) and describe locations and regions.",
     ["Combine cardinal points (东, 南, 西, 北) into regions like 东北, 西南.", "Contrast 地方, 地点, 方向, and 附近."],
     [g("Chinese Compass Order: 东南西北", "东 / 南 / 西 / 北 + 方 / 边", "Note that compound directions in Chinese put East/West before North/South (东北, 西南).", [("他去过中国的东北和西南。", "Tā qù guo Zhōng guó de dōng běi hé xī nán.", "He has been to Northeast and Southwest China.")])],
     ["城市", "市", "地点", "地方", "方向", "附近", "东", "东北", "东方", "东南", "南", "南方", "西", "西北", "西方", "西南", "北", "北方", "中间", "面前", "身边", "外地", "世界", "国家", "来自"]),

    ("hsk3-06-weather-seasons", "Seasons, Weather & Nature",
     "Describe the four seasons, wind, temperature, mountains, rivers, seas, and sky.",
     ["Name the four seasons (春天, 夏天, 秋天, 冬天) and seasonal weather (刮风, 凉快).", "Describe natural scenery: 山, 河, 海, 树, 草, 太阳, 月亮."],
     [g("Weather Verb 刮风", "刮 + 风 (刮大风)", "Wind uses the verb 刮 (guā, blow/scrape) rather than 下.", [("秋天到了，天气很凉快，经常刮风。", "Qiū tiān dào le, tiān qì hěn liáng kuai, jīng cháng guā fēng.", "Autumn has arrived; the weather is cool and it often blows wind.")])],
     ["四季", "季", "季节", "春天", "夏天", "秋天", "冬天", "风", "刮", "凉快", "太阳", "月亮", "山", "河", "海", "树", "草", "草地", "花园", "园", "开花", "环境", "动物园"]),

    ("hsk3-07-health-body", "Health, Hospital & Fitness",
     "Describe colds, fevers, weight, height, teeth, and healthy daily habits.",
     ["Talk about symptoms (发烧, 感冒, 住院, 出院) and body parts (脸, 嘴, 牙, 耳朵, 腿, 头发).", "Describe build (胖, 瘦, 矮, 身高) and exercise (锻炼)."],
     [g("Expressing Health & Physical State", "感冒了 / 发烧了 / 出院了", "Change-of-state 了 is standard when reporting a sudden illness or recovery.", [("他昨天发烧了，今天好多了。", "Tā zuó tiān fā shāo le, jīn tiān hǎo duō le.", "He had a fever yesterday and is much better today.")])],
     ["健康", "感冒", "发烧", "病人", "住院", "出院", "检查", "锻炼", "胖", "瘦", "矮", "身高", "脸", "嘴", "牙", "牙刷", "刷", "耳朵", "腿", "头发", "心里", "渴", "饿", "饱"]),

    ("hsk3-08-food-dining", "Cuisine, Drinks & Tableware",
     "Read menus, order takeout, name fruits, snacks, drinks, and use chopsticks, bowls, and spoons.",
     ["Order using 菜单 and 外卖; describe tastes (甜, 新鲜).", "Use dining items: 碗, 盘子, 筷子, 勺子, 瓶子."],
     [g("Verb 尝 (Try/Taste) and Flavors", "尝 + 一下 + Noun", "Use 尝 (cháng) with 一下 to invite someone to taste a dish.", [("你尝一下这个蛋糕，很甜。", "Nǐ cháng yí xià zhè gè dàn gāo, hěn tián.", "Try this cake; it is very sweet.")])],
     ["菜单", "外卖", "蛋糕", "方便面", "糖", "甜", "啤酒", "酒", "矿泉水", "饮料", "冰", "冰激凌", "西瓜", "香蕉", "新鲜", "尝", "碗", "盘子", "筷子", "勺子", "瓶子", "鸡", "牛", "羊", "马", "大熊猫", "动物"]),

    ("hsk3-09-shopping-banking", "Shopping, Money & Banking",
     "Open bank cards, use credit cards, receive gifts and mail, and weigh goods in 斤 or 公斤.",
     ["Count prices and units with 角, 毛, 斤, 公斤, 双.", "Use bank & exchange verbs (借, 还, 换, 收, 收到, 发)."],
     [g("Borrowing & Returning: 借 vs. 还", "向/跟 + Person + 借 + Noun / 把…还给…", "借 means borrow/lend depending on context; 还 (huán) means to return something borrowed.", [("我从图书馆借了两本书，下周还。", "Wǒ cóng tú shū guǎn jiè le liǎng běn shū, xià zhōu huán.", "I borrowed two books from the library and will return them next week.")])],
     ["银行", "银行卡", "信用卡", "卡", "角", "毛", "斤", "公斤", "双", "借", "还", "换", "收", "收到", "礼物", "信", "邮件", "邮箱", "封", "发", "名" if False else "名单"]),

    ("hsk3-10-home-chores", "Home, Furniture & Chores",
     "Describe rooms, stairs, elevators, air-conditioning, cleaning, and taking showers.",
     ["Use household verbs: 搬, 搬家, 打扫, 扫, 洗澡, 关, 放.", "Name home features: 屋子, 房子, 卫生间, 冰箱, 洗衣机, 空调, 沙发, 灯."],
     [g("Result Adjective 干净 with 打扫", "把 + Place + 打扫干净", "Combine 打扫 (clean) with 干净 (clean/tidy) as a resultative verb phrase.", [("我把房间打扫得很干净。", "Wǒ bǎ fáng jiān dǎ sǎo de hěn gān jìng.", "I cleaned the room very clean.")])],
     ["房子", "屋子", "小区", "卫生间", "层", "楼梯", "电梯", "沙发", "灯", "空调", "冰箱", "洗衣机", "搬", "搬家", "打扫", "扫", "干净", "脏", "洗澡", "关", "放"]),

    ("hsk3-11-clothing-accessories", "Clothing, Footwear & Everyday Gear",
     "Talk about coats, shirts, skirts, shorts, shoes, umbrellas, and appearance.",
     ["Name clothing items (大衣, 衬衫, 裙子, 短裤, 上衣, 雨衣, 鞋) and accessories (伞).", "Describe length, age, and fit (短, 旧, 合适, 可爱)."],
     [g("Expressing Fit with 合适", "这双鞋很合适 / 大小合适", "合适 (hé shì) describes clothing, times, or choices that fit well.", [("这件衬衫的颜色很合适。", "Zhè jiàn chèn shān de yán sè hěn hé shì.", "The color of this shirt fits well.")])],
     ["大衣", "衬衫", "上衣", "裙子", "短裤", "雨衣", "鞋", "伞", "短", "旧", "合适", "可爱", "蓝", "黄色", "大小"]),

    ("hsk3-12-tech-media", "Technology, Photography & News",
     "Use cameras, headphones, e-books, websites, phones, and talk about news and photos.",
     ["Use tech terms: 关机, 开机, 电子书, 网站, 耳机, 相机, 号码.", "Talk about photography (照, 照相, 拍照, 照片) and news (新闻, 报纸)."],
     [g("Separable Photo Verbs: 照相 & 拍照", "拍一张照片 / 照相", "Use 张 (zhāng) as the measure word for flat objects like 照片 (photos) and 纸 (paper).", [("我们在这儿拍一张照片吧。", "Wǒ men zài zhèr pāi yì zhāng zhào piàn ba.", "Let's take a photo here.")])],
     ["电", "耳机", "开机", "关机", "电子书", "网站", "相机", "照", "照相", "拍照", "照片", "报纸", "新闻", "号码", "纸", "张"]),

    ("hsk3-13-sports-culture", "Sports, Games & Cultural Events",
     "Discuss badminton, tennis, matches, sports meets, music, performances, and holidays.",
     ["Talk about competitions (比赛, 运动会, 运动员, 得分, 球场).", "Describe hobbies and festivals (音乐, 游戏, 晚会, 节目, 节日, 过节, 新年)."],
     [g("Participating with 参加", "参加 + 比赛 / 晚会 / 运动会", "参加 (cān jiā) means to take part in an organized event or activity.", [("很多同学参加了学校的运动会。", "Hěn duō tóng xué cān jiā le xué xiào de yùn dòng huì.", "Many classmates took part in the school sports meet.")])],
     ["体育", "体育馆", "球场", "网球", "羽毛球", "比赛", "运动会", "运动员", "得分", "跳", "爬", "参加", "音乐", "表演", "节目", "晚会", "游戏", "节日", "节", "过节", "新年", "历史", "文化", "画家"]),

    ("hsk3-14-emotions-attitudes", "Emotions, Attitudes & Character",
     "Express happiness, anger, worry, fear, enthusiasm, and personal qualities.",
     ["Describe feelings: 开心, 满意, 难过, 生气, 着急, 担心, 害怕, 怕, 哭.", "Describe traits: 聪明, 努力, 认真, 热情, 关心, 难看, 难听."],
     [g("Expressing Feeling with 感到", "感到 + 开心 / 满意 / 难过", "感到 (gǎn dào) introduces an internal emotional state.", [("听到这个消息，大家都很开心。", "Tīng dào zhè gè xiāo xi, dà jiā dōu hěn kāi xīn.", "Hearing this news, everyone was very happy.")])],
     ["开心", "满意", "难过", "生气", "着急", "担心", "放心", "害怕", "怕", "哭", "感到", "关心", "关注", "热情", "聪明", "努力", "认真", "难看", "难听", "奇怪", "感兴趣", "兴趣", "喜爱"]),

    ("hsk3-15-thinking-decisions", "Thinking, Memory & Decisions",
     "State opinions, mistaken assumptions, beliefs, choices, and carefulness.",
     ["Contrast 认为 (think/consider) vs. 以为 (mistakenly assume).", "Discuss decisions and understanding (决定, 选择, 选, 相信, 明白, 清楚, 忘记, 记, 懂得, 了解, 认得)."],
     [g("Thought vs. Mistaken Assumption: 认为 vs. 以为", "我以为…，其实…", "Use 以为 when what you thought turned out to be wrong; use 认为 for a considered opinion.", [("我以为今天放假，其实还要上课。", "Wǒ yǐ wéi jīn tiān fàng jià, qí shí hái yào shàng kè.", "I thought today was a holiday; actually we still have class.")])],
     ["认为", "以为", "相信", "明白", "清楚", "懂得", "了解", "认得", "记", "忘记", "决定", "选择", "选", "同意", "其实", "大概", "好像", "看来", "小心", "注意"]),

    ("hsk3-16-communication-stories", "Dialogue, Stories & Language",
     "Chat with friends, ask and answer questions, tell stories, and read sentences.",
     ["Use speech verbs: 聊天儿, 聊, 讲, 回答, 对话, 听说.", "Use measure words 句 and 段 for sentences and paragraphs."],
     [g("Chatting with 聊天儿", "跟/和 + Person + 聊天儿", "聊天儿 is a separable verb; insert the partner with 跟 before the verb.", [("我常跟朋友在网上聊天儿。", "Wǒ cháng gēn péng you zài wǎng shang liáo tiān.", "I often chat with friends online.")])],
     ["对话", "故事", "讲", "回答", "聊", "聊天儿", "听说", "语言", "外语", "句", "句子", "段", "声", "声音", "页", "例子" if False else "比如", "水平", "重要" if False else "有名", "有用"]),

    ("hsk3-17-actions-change", "Actions, Change & Results",
     "Describe changing states, dropping/losing items, fixing, carrying, and achieving goals.",
     ["Use change verbs (变, 变成, 变化, 发展, 提高).", "Use everyday action verbs (带, 丢, 试, 用, 查, 养, 接, 遇到, 遇见, 结束, 坚持)."],
     [g("Transformation with 变成", "A + 变成 + B", "Use 变成 (biàn chéng) to describe one thing turning into something else.", [("几年不见，小村子变成了大城市。", "Jǐ nián bú jiàn, xiǎo cūn zi biàn chéng le dà chéng shì.", "After a few years, the small village turned into a big city.")])],
     ["变", "变成", "变化", "发展", "提高", "带", "丢", "试", "用", "查", "养", "接", "遇到", "遇见", "结束", "坚持", "生活", "出生", "发生", "发现", "需要", "影响", "帮助"]),

    ("hsk3-18-time-frequency", "Time, Sequence & Frequency",
     "Express 'just now', 'soon', 'always', 'finally', 'again', and before/after relationships.",
     ["Distinguish 刚 / 刚才 / 刚刚 and 以前 / 以后 / 后来.", "Use frequency adverbs: 常, 常常, 总是, 一直, 又, 终于, 马上."],
     [g("刚 (Just) vs. 刚才 (Just Now)", "刚 + Verb vs. 刚才 + Subject/Verb", "刚 is an adverb placed right before the verb; 刚才 is a time noun meaning a moment ago.", [("他刚刚离开办公室。", "Tā gāng gāng lí kāi bàn gōng shì.", "He just left the office.")])],
     ["刚", "刚才", "刚刚", "马上", "终于", "已经" if False else "一直", "总", "总是", "常", "常见", "常用", "常常", "平时", "半天", "刻", "久", "好久", "不久", "以后", "以前", "后来", "前天", "前年", "后天", "后年", "周末", "最近", "最后", "又", "先", "然后", "才"]),

    ("hsk3-19-quantities-comparisons", "Quantities, Scope & Comparisons",
     "Compare things with 一样, express 'altogether', 'almost', 'even more', and measure repetitions.",
     ["Compare similarity with 跟/和…一样 and progressive change with 越…越….", "Use scope words: 一共, 几乎, 差不多, 好多, 以上, 以下, 以外, 除了."],
     [g("Similarity with 一样 & Progressive 越…越…", "A + 跟 + B + 一样 / 越 + Adj + 越 + Adj", "Use 一样 for 'the same as', and 越…越… for 'the more..., the more...'.", [("中文越学越有意思。", "Zhōng wén yuè xué yuè yǒu yì si.", "The more you study Chinese, the more interesting it gets.")])],
     ["一样", "一般", "越", "更", "极", "比较", "差不多", "几乎", "一共", "好多", "一块儿", "遍", "米", "以上", "以下", "以外", "除了", "其他", "别的", "别人", "一样" if False else "相同" if False else "不同", "种"]),

    ("hsk3-20-ba-bei-prepositions", "Disposal (把), Passive (被) & Prepositions",
     "Build core HSK 3 sentence structures using 把, 被, 为, 为了, 关于, 根据, 向, 像.",
     ["Use 把 to focus on what happens to a definite object.", "Use 被 to form passive sentences and 根据/关于/为了 to frame topics and purposes."],
     [g("The 把 Disposal Construction", "Subject + 把 + Object + Verb + Result/Other", "Use 把 when an action moves, changes, or disposes of a specific object.", [("请把门关上。", "Qǐng bǎ mén guān shàng.", "Please close the door.")])],
     ["把", "被", "为", "为了", "关于", "根据", "有关", "向", "像", "直到", "除了" if False else "对" if False else "跟" if False else "行"]),

    ("hsk3-21-conjunctions-conditionals", "Conjunctions & Conditional Clauses",
     "Connect complex ideas using 不但…而且, 如果…的话, 只要, 只有, 可是, 或者.",
     ["Combine progressive points with 不但…而且….", "Express conditions with 如果(…的话), 只要 (as long as), and 只有 (only if)."],
     [g("Progressive Addition: 不但…而且…", "不但 + Clause A，而且 + Clause B", "Link two related facts where the second goes further than the first.", [("他不但会说汉语，而且写得很好。", "Tā bú dàn huì shuō Hàn yǔ, ér qiě xiě de hěn hǎo.", "He not only speaks Chinese, but also writes very well.")])],
     ["不但", "而且", "如果", "的话", "可是", "或", "或者", "只要", "只有", "只是", "只能", "除了" if False else "一边"]),

    ("hsk3-22-modals-adverbs", "Modals, Adverbs & Negation Nuances",
     "Express obligation (应该, 必须, 该), certainty (一定, 当然), willingness (愿意), and nuanced negation.",
     ["Distinguish 必须 (must), 应该/该 (should), and 愿意 (willing to).", "Use 一定, 当然, 挺, 特别, and negated forms 不用, 不见, 不行."],
     [g("Obligation with 应该 & 必须", "Subject + 应该 / 必须 + Verb", "应该 expresses moral or practical 'should'; 必须 expresses strict 'must'.", [("我们应该多喝水。", "Wǒ men yīng gāi duō hē shuǐ.", "We should drink more water.")])],
     ["应该", "该", "必须", "一定", "当然", "愿意", "挺", "特别", "不用", "不见", "不行", "可", "最好", "分开"]),

    ("hsk3-23-complement-particles", "Complements, Particles & Multi-Reading Verbs",
     "Master HSK 3 structural particles (得 dé/děi, 地 dì), action results (受到, 得到), and polyphonic characters.",
     ["Distinguish 得 (dé obtain, děi must) and 地 (dì ground) from HSK 2 particle usages.", "Use compound result verbs like 受到, 得到, 长大."],
     [g("Modal 得 (děi): Have to / Must", "Subject + 得 (děi) + Verb", "When pronounced děi, 得 means 'must' or 'have to' in spoken Mandarin.", [("我得早点儿回家。", "Wǒ děi zǎo diǎnr huí jiā.", "I have to go home a bit early.")])],
     ["得#83", "得#84", "得到", "受到", "受", "地", "长", "干", "中", "子", "只"]),

    ("hsk3-24-daily-expressions", "Useful Daily Expressions & Collocations",
     "Use high-frequency conversational phrases like 怎么办, 怎样, 容易, 方便, 安静, 安全, 机会.",
     ["Ask how to handle situations with 怎么办 and 怎样.", "Describe environments and practicality with 安静, 安全, 方便, 容易, 难."],
     [g("Asking What to Do: 怎么办", "Situation + 怎么办？", "Use 怎么办 (zěn me bàn) when asking how to handle a dilemma.", [("我的手机丢了，怎么办？", "Wǒ de shǒu jī diū le, zěn me bàn?", "My phone is lost; what should I do?")])],
     ["怎么办", "怎样", "容易", "难", "方便", "安静", "安全", "机会", "假" if False else "假期", "公共" if False else "公园"]),

    ("hsk3-25-comprehensive-review", "HSK 3 Synthesis & Nuanced Vocabulary",
     "Consolidate remaining HSK 3 words and subtle contrasts across time, actions, and descriptions.",
     ["Synthesize remaining HSK 3 vocabulary across travel, work, and daily life.", "Verify mastery of all 500 HSK 3 entries through mixed review."],
     [g("Framing Time & Scope with 在…下 / 时", "在…的时候 / 最后 / 终于", "Combine time expressions and adverbs to narrate complete multi-step events.", [("最后，我们终于完成了作业。", "Zuì hòu, wǒ men zhōng yú wán chéng le zuò yè.", "In the end, we finally finished our homework.")])],
     []),
]


def resolve_specs(entries: list[dict], specs: list[tuple], level: int) -> list[dict]:
    """Maps curated thematic specs to exact (hskLevel, sourceOrder) entries and distributes any leftover entries cleanly."""
    level_entries = [e for e in entries if e["hskLevel"] == level]
    by_order = {e["sourceOrder"]: e for e in level_entries}
    by_word: dict[str, list[dict]] = {}
    for e in level_entries:
        by_word.setdefault(e["simplified"], []).append(e)

    assigned_orders: set[int] = set()
    lessons = []

    for idx, (slug, title, summary, objectives, grammar_notes, tokens) in enumerate(specs, start=1):
        entry_refs = []
        for tok in tokens:
            if "#" in tok:
                word, order_str = tok.split("#", 1)
                order = int(order_str)
                match = by_order.get(order)
                if not match or match["simplified"] != word:
                    # Fallback for alternate dataset orderings (e.g. open-licensed hsk3_words.json).
                    candidates = [c for c in by_word.get(word, []) if c["sourceOrder"] not in assigned_orders]
                    if not candidates:
                        raise ValueError(f"Spec mismatch for L{level} {tok}: got {match}")
                    match = candidates[0]
            else:
                candidates = [c for c in by_word.get(tok, []) if c["sourceOrder"] not in assigned_orders]
                if not candidates:
                    continue
                match = candidates[0]
            if match["sourceOrder"] not in assigned_orders:
                assigned_orders.add(match["sourceOrder"])
                entry_refs.append({
                    "hskLevel": level,
                    "sourceOrder": match["sourceOrder"],
                    "simplified": match["simplified"],
                })
        lessons.append({
            "slug": slug,
            "hskLevel": level,
            "lessonNumber": idx,
            "title": title,
            "summary": summary,
            "estimatedMinutes": 15 if level == 1 else 18,
            "objectives": objectives,
            "grammarNotes": grammar_notes,
            "entryRefs": entry_refs,
        })

    # Assign any unallocated entries from this level into the final review/synthesis or under-filled lessons
    leftovers = [e for e in level_entries if e["sourceOrder"] not in assigned_orders]
    if leftovers:
        if level == 3:
            # Put into final synthesis lesson or balance across L3 lessons < 22 entries
            for e in leftovers:
                target = min(lessons, key=lambda l: len(l["entryRefs"]))
                if len(lessons[-1]["entryRefs"]) < 24:
                    target = lessons[-1]
                assigned_orders.add(e["sourceOrder"])
                target["entryRefs"].append({
                    "hskLevel": level,
                    "sourceOrder": e["sourceOrder"],
                    "simplified": e["simplified"],
                })
        else:
            for e in leftovers:
                target = min(lessons, key=lambda l: len(l["entryRefs"]))
                assigned_orders.add(e["sourceOrder"])
                target["entryRefs"].append({
                    "hskLevel": level,
                    "sourceOrder": e["sourceOrder"],
                    "simplified": e["simplified"],
                })

    return lessons


UPPER_LEVEL_COUNTS = {4: 40, 5: 64, 6: 72, 7: 160}

UPPER_THEMES: list[tuple[str, str, tuple[str, ...]]] = [
    ("idioms", "Idioms & Literary Expressions", ("idiom",)),
    ("law_gov", "Governance, Law & Society", (
        "law", "legal", "court", "judge", "crime", "criminal", "police", "punish", "prison",
        "govern", "policy", "nation", "state", "citizen", "right", "duty", "vote", "election",
        "military", "army", "war", "peace", "treaty", "constitution", "justice", "official",
        "regime", "parliament", "public", "republic", "diplomacy", "tax", "regulate", "rule",
    )),
    ("econ_finance", "Economy, Trade & Finance", (
        "economy", "economic", "finance", "financial", "bank", "money", "fund", "price", "cost",
        "profit", "trade", "market", "commerce", "company", "enterprise", "invest", "stock",
        "debt", "salary", "wage", "budget", "wealth", "poverty", "currency", "contract",
        "consume", "retail", "export", "import", "loan", "interest", "tax", "asset",
    )),
    ("work_mgmt", "Careers, Management & Industry", (
        "work", "job", "career", "employ", "profession", "manage", "supervise", "office",
        "factory", "industry", "project", "plan", "organize", "produce", "manufacture",
        "efficiency", "cooperate", "negotiate", "colleague", "leader", "staff", "promote",
        "retire", "duty", "task", "craft", "skill", "enterprise", "business",
    )),
    ("science_tech", "Science, Engineering & Tech", (
        "science", "scientific", "technology", "technical", "machine", "device", "engine",
        "electric", "electronic", "digital", "data", "network", "internet", "software",
        "signal", "energy", "nuclear", "chemical", "physics", "math", "experiment",
        "invent", "laboratory", "satellite", "robot", "computer", "program", "system",
    )),
    ("nature_ecology", "Nature, Geography & Ecology", (
        "nature", "natural", "earth", "mountain", "river", "sea", "ocean", "lake", "forest",
        "tree", "plant", "flower", "animal", "bird", "fish", "insect", "weather", "climate",
        "wind", "rain", "snow", "star", "environment", "ecology", "pollution", "soil",
        "mineral", "desert", "island", "valley", "continent", "coast", "harvest", "crop",
    )),
    ("health_body", "Health, Medicine & Body", (
        "health", "medical", "medicine", "doctor", "hospital", "disease", "ill", "sick",
        "cure", "treat", "symptom", "pain", "hurt", "wound", "blood", "bone", "heart",
        "lung", "stomach", "brain", "eye", "ear", "muscle", "breath", "sleep", "awake",
        "nutrition", "diet", "virus", "patient", "clinic", "surgery", "pulse",
    )),
    ("home_daily", "Daily Living, Food & Travel", (
        "house", "room", "home", "kitchen", "furniture", "door", "window", "clothes", "wear",
        "dress", "shoe", "wash", "clean", "cook", "food", "meal", "fruit", "vegetable",
        "meat", "drink", "tea", "wine", "shop", "travel", "hotel", "traffic", "road",
        "vehicle", "station", "ticket", "luggage", "apartment", "neighborhood",
    )),
    ("arts_media", "Arts, Media & Culture", (
        "art", "music", "song", "dance", "paint", "draw", "film", "movie", "theater", "stage",
        "novel", "poem", "poetry", "literature", "literary", "book", "publish", "press",
        "news", "broadcast", "report", "photo", "museum", "tradition", "culture", "custom",
        "festival", "religion", "sculpture", "opera", "rhythm",
    )),
    ("edu_thought", "Knowledge, Research & Thought", (
        "school", "university", "study", "learn", "teach", "exam", "knowledge", "theory",
        "concept", "logic", "reason", "think", "thought", "mind", "memory", "understand",
        "analyze", "summarize", "prove", "principle", "philosophy", "history", "language",
        "research", "academic", "scholar", "wisdom", "method", "inspect",
    )),
    ("emotion_trait", "Emotions, Character & Attitudes", (
        "feel", "emotion", "mood", "happy", "joy", "sad", "sorrow", "angry", "fear", "worry",
        "anxious", "nervous", "surprise", "proud", "shy", "honest", "brave", "kind", "generous",
        "selfish", "lazy", "diligent", "patient", "attitude", "temper", "regret", "hope",
        "confident", "modest", "stubborn", "enthusiasm",
    )),
    ("social_rel", "Relationships & Social Life", (
        "family", "parent", "father", "mother", "child", "husband", "wife", "friend",
        "neighbor", "guest", "host", "marry", "wedding", "greet", "invite", "visit",
        "respect", "apologize", "praise", "blame", "criticize", "persuade", "encourage",
        "promise", "trust", "quarrel", "forgive", "reputation", "manner",
    )),
    ("comm_language", "Communication & Discourse", (
        "say", "speak", "talk", "tell", "ask", "answer", "reply", "discuss", "argue",
        "debate", "explain", "describe", "express", "declare", "announce", "inform",
        "whisper", "shout", "statement", "meaning", "symbol", "tone", "emphatically",
    )),
    ("time_change", "Time, Process & Degree", (
        "time", "period", "era", "century", "future", "past", "recent", "sudden", "gradual",
        "permanent", "temporary", "increase", "decrease", "grow", "develop", "change",
        "transform", "vary", "maintain", "continue", "begin", "end", "degree", "extent",
        "proportion", "frequency", "originally", "eventually", "meanwhile",
    )),
    ("action_motion", "Actions, Motion & Physical Dynamics", (
        "move", "push", "pull", "throw", "catch", "hold", "grab", "break", "build", "open",
        "close", "cut", "hit", "run", "jump", "climb", "fall", "rise", "carry", "turn",
        "press", "strike", "chase", "escape", "scatter", "collect", "hide", "search",
    )),
    ("core_structure", "Essential Vocabulary & Expressions", ()),
]


def load_phrases_by_word() -> dict[str, list[dict]]:
    by_word: dict[str, list[dict]] = defaultdict(list)
    if not PHRASES_PATH.exists():
        return by_word
    with gzip.open(PHRASES_PATH, "rt", encoding="utf-8") as f:
        phrases = json.load(f)
    for p in phrases:
        for w in p.get("matchedWords") or []:
            by_word[w].append(p)
    for w in by_word:
        by_word[w].sort(key=lambda item: (item.get("hskLevel", 7), len(item.get("chineseText", ""))))
    return by_word


def classify_upper_entry(entry: dict) -> str:
    reading = entry["readings"][0]
    pos = (reading.get("posTags") or "").lower()
    text = (reading.get("fullDefinition") or "").lower()
    if "idiom" in pos or "idiom" in text or (len(entry["simplified"]) == 4 and entry["hskLevel"] >= 6):
        return "idioms"
    tokens = set(re.findall(r"[a-z]+", text))
    best_theme = "core_structure"
    best_hits = 0
    for key, _, kws in UPPER_THEMES[:-1]:
        if key == "idioms":
            continue
        hits = sum(1 for kw in kws if kw in tokens or (len(kw) >= 6 and kw in text))
        if hits > best_hits:
            best_hits = hits
            best_theme = key
    if best_hits == 0 and ("v." in pos):
        return "action_motion"
    return best_theme


def gspec(
    title: str,
    pattern: str,
    explanation: str,
    anchors: tuple[str, ...],
    examples: list[tuple[str, str, str]],
    idiom: bool = False,
) -> dict:
    return {
        "title": title,
        "pattern": pattern,
        "explanation": explanation,
        "anchors": anchors,
        "examples": examples,
        "idiom": idiom,
    }


UPPER_GRAMMAR_BANK: dict[int, list[dict]] = {
    4: [
        gspec(
            "Logical Premise: 既然…就…",
            "既然 + Clause A, (那么) + S + 就 + Clause B",
            "Introduces a known or accepted premise and draws a natural conclusion or suggestion from it, unlike 因为…所以… which states neutral cause and effect.",
            ("既然",),
            [
                ("既然你已经决定了，就不要后悔。", "Jìrán nǐ yǐjīng juédìng le, jiù búyào hòuhuǐ.", "Since you have already decided, don't regret it."),
                ("既然下雨了，我们就打车去吧。", "Jìrán xiàyǔ le, wǒmen jiù dǎchē qù ba.", "Since it's raining, let's take a taxi."),
            ],
        ),
        gspec(
            "Unconditional Scope: 无论…都…",
            "无论 + Question Word / A 还是 B, S + 都 / 也 + VP",
            "Expresses that an outcome remains unchanged regardless of any condition or alternative.",
            ("无论", "不管"),
            [
                ("无论发生什么事，我都支持你。", "Wúlùn fāshēng shénme shì, wǒ dōu zhīchí nǐ.", "No matter what happens, I will support you."),
                ("无论天气冷还是热，他每天都跑步。", "Wúlùn tiānqì lěng háishi rè, tā měitiān dōu pǎobù.", "Whether the weather is cold or hot, he runs every day."),
            ],
        ),
        gspec(
            "Hypothetical Concession: 即使…也…",
            "即使 + Hypothetical Clause, S + 也 + VP",
            "Marks a concession about an unrealized or hypothetical situation, whereas 虽然…但是… refers to a known fact.",
            ("即使", "就算"),
            [
                ("即使很忙，他也会给妈妈打电话。", "Jíshǐ hěn máng, tā yě huì gěi māma dǎ diànhuà.", "Even if he is very busy, he still calls his mom."),
                ("即使失败了，我们也学到了经验。", "Jíshǐ shībài le, wǒmen yě xuédào le jīngyàn.", "Even if we failed, we still gained experience."),
            ],
        ),
        gspec(
            "Progressive Addition: 不仅…而且…",
            "不仅 + Clause A, 而且 / 还 + Clause B",
            "Connects two progressive facts or qualities; when subjects match, place 不仅 after the subject, and when they differ, place it before the subject.",
            ("不仅", "不但", "而且"),
            [
                ("她不仅聪明，而且非常努力。", "Tā bùjǐn cōngming, érqiě fēicháng nǔlì.", "She is not only smart, but also very hardworking."),
                ("这家饭馆不仅菜好吃，而且价格合理。", "Zhè jiā fànguǎn bùjǐn cài hǎochī, érqiě jiàgé hélǐ.", "This restaurant not only has tasty food, but also reasonable prices."),
            ],
        ),
        gspec(
            "Sufficient Condition: 只要…就…",
            "只要 + Condition, S + 就 + Result",
            "States a sufficient condition: meeting this condition guarantees the result (contrast with 只有…才… for necessary conditions).",
            ("只要",),
            [
                ("只要每天坚持练习，就能提高水平。", "Zhǐyào měitiān jiānchí liànxí, jiù néng tígāo shuǐpíng.", "As long as you keep practicing daily, you can improve your level."),
                ("只要你提前说，我就去接你。", "Zhǐyào nǐ tíqián shuō, wǒ jiù qù jiē nǐ.", "As long as you tell me in advance, I'll pick you up."),
            ],
        ),
        gspec(
            "Necessary Condition: 只有…才…",
            "只有 + Necessary Condition, S + 才 + Result",
            "Marks the sole condition required for a result to occur; always pairs with 才 rather than 就.",
            ("只有", "才能"),
            [
                ("只有通过考试，才能拿到证书。", "Zhǐyǒu tōngguò kǎoshì, cái néng nádào zhèngshū.", "Only by passing the exam can you receive the certificate."),
                ("只有认真听讲，才听得懂。", "Zhǐyǒu rènzhēn tīngjiǎng, cái tīngdedǒng.", "Only by listening carefully can you understand."),
            ],
        ),
        gspec(
            "Concessive Contrast: 尽管…但是…",
            "尽管 + Fact, (但是 / 可是 / 却) + Contrasting Fact",
            "Formal written-leaning variant of 虽然…但是…, emphasizing an obstacle or concession that did not prevent the second clause.",
            ("尽管",),
            [
                ("尽管路很远，他还是按时到了。", "Jǐnguǎn lù hěn yuǎn, tā háishi ànshí dào le.", "Although the road was far, he still arrived on time."),
                ("尽管我提醒过他，他还是忘了。", "Jǐnguǎn wǒ tíxǐngguo tā, tā háishi wàng le.", "Even though I reminded him, he still forgot."),
            ],
        ),
        gspec(
            "Unexpected Turn: 虽然…却…",
            "虽然 + Clause A, S + 却 + Clause B",
            "Adverb 却 always sits after the subject and before the verb, lending a sharper or more reflective contrast than 但是.",
            ("虽然", "却"),
            [
                ("他虽然年纪不大，却很有经验。", "Tā suīrán niánjì bù dà, què hěn yǒu jīngyàn.", "Although he isn't old, he is very experienced."),
                ("这件事虽然小，却非常重要。", "Zhè jiàn shì suīrán xiǎo, què fēicháng zhòngyào.", "Although this matter is small, it is very important."),
            ],
        ),
        gspec(
            "Dual Aspects: 一方面…另一方面…",
            "一方面 + Clause A, 另一方面 + Clause B",
            "Structures balanced arguments, pros and cons, or two parallel reasons.",
            ("一方面", "另一方面"),
            [
                ("一方面想节省时间，另一方面又怕出错。", "Yì fāngmiàn xiǎng jiéshěng shíjiān, lìng yì fāngmiàn yòu pà chūcuò.", "On one hand I want to save time; on the other I fear making mistakes."),
                ("运动一方面增强体质，另一方面减轻压力。", "Yùndòng yì fāngmiàn zēngqiáng tǐzhì, lìng yì fāngmiàn jiǎnqīng yālì.", "Exercise strengthens the body on one hand and reduces stress on the other."),
            ],
        ),
        gspec(
            "Co-varying Change: 随着…",
            "随着 + Noun / VP, S + VP (越来越 / 逐渐)",
            "Tracks how a main clause evolves in tandem with a developing trend or passing time.",
            ("随着",),
            [
                ("随着科技的发展，生活越来越方便。", "Suízhe kējì de fāzhǎn, shēnghuó yuèláiyuè fāngbiàn.", "With the development of technology, life is getting more convenient."),
                ("随着天气变暖，花儿都开了。", "Suízhe tiānqì biàn nuǎn, huār dōu kāi le.", "As the weather warms up, all the flowers bloom."),
            ],
        ),
        gspec(
            "Point of View: 对于…来说",
            "对于 + Person / Group + 来说, Comment",
            "Frames an opinion or evaluation from a specific person's or group's perspective.",
            ("对于", "来说"),
            [
                ("对于初学者来说，声调最难。", "Duìyú chūxuézhě láishuō, shēngdiào zuì nán.", "For beginners, tones are the hardest part."),
                ("对于他来说，健康比钱更重要。", "Duìyú tā láishuō, jiànkāng bǐ qián gèng zhòngyào.", "For him, health matters more than money."),
            ],
        ),
        gspec(
            "Means & Channel: 通过…",
            "通过 + Method / Process, S + VP",
            "Highlights the means, channel, or experience through which a result is achieved.",
            ("通过",),
            [
                ("我通过看中文电影提高了听力。", "Wǒ tōngguò kàn Zhōngwén diànyǐng tígāo le tīnglì.", "I improved my listening by watching Chinese movies."),
                ("大家通过讨论找到了解决办法。", "Dàjiā tōngguò tǎolùn zhǎodào le jiějué bànfǎ.", "Everyone found a solution through discussion."),
            ],
        ),
        gspec(
            "Following Standards: 按照…",
            "按照 + Rule / Plan / Order, S + VP",
            "States compliance with a guideline, requirement, schedule, or criterion.",
            ("按照", "符合"),
            [
                ("请按照要求填写这张表格。", "Qǐng ànzhào yāoqiú tiánxiě zhè zhāng biǎogé.", "Please fill out this form according to the requirements."),
                ("我们按照计划完成了任务。", "Wǒmen ànzhào jìhuà wánchéng le rènwu.", "We completed the task according to plan."),
            ],
        ),
        gspec(
            "Formal Cause: 由于…因此…",
            "由于 + Cause, 因此 / 所以 + Consequence",
            "More formal than 因为…所以…, frequently used in reports, announcements, and explanatory prose.",
            ("由于", "因此"),
            [
                ("由于航班延误，会议推迟了。", "Yóuyú hángbān yánwù, huìyì tuīchí le.", "Due to the flight delay, the meeting was postponed."),
                ("他准备充分，因此表现得非常自信。", "Tā zhǔnbèi chōngfèn, yīncǐ biǎoxiàn de fēicháng zìxìn.", "He was well prepared, and therefore appeared very confident."),
            ],
        ),
        gspec(
            "Realization: 原来…",
            "原来 + Newly Discovered Fact",
            "Expresses sudden realization of a truth previously misunderstood, or refers to an original past state.",
            ("原来",),
            [
                ("原来你就是王老师的学生！", "Yuánlái nǐ jiù shì Wáng lǎoshī de xuésheng!", "So you're Teacher Wang's student!"),
                ("他原来住在上海，后来搬到了北京。", "Tā yuánlái zhù zài Shànghǎi, hòulái bāndào le Běijīng.", "He originally lived in Shanghai and later moved to Beijing."),
            ],
        ),
        gspec(
            "Surprising Fact: 竟然…",
            "S + 竟然 + VP",
            "Signals strong surprise that an unexpected fact actually happened, stronger than 没想到.",
            ("竟然", "居然"),
            [
                ("他竟然一个人爬上了山顶。", "Tā jìngrán yígè rén páshàng le shāndǐng.", "He actually climbed to the summit all by himself!"),
                ("这么简单的题，我竟然做错了。", "Zhème jiǎndān de tí, wǒ jìngrán zuòcuò le.", "Such an easy question, and yet I got it wrong!"),
            ],
        ),
        gspec(
            "Rhetorical Challenge: 难道…吗",
            "难道 + Clause + 吗？",
            "Turns a yes/no question into an emphatic rhetorical pushback expecting the opposite answer.",
            ("难道",),
            [
                ("难道你不知道明天要考试吗？", "Nándào nǐ bù zhīdào míngtiān yào kǎoshì ma?", "Don't you know there's an exam tomorrow?"),
                ("难道这不是最好的办法吗？", "Nándào zhè bú shì zuì hǎo de bànfǎ ma?", "Isn't this the best solution?"),
            ],
        ),
        gspec(
            "Pressed Inquiry: 到底…",
            "S + 到底 + Question / VP",
            "Conveys impatience or insistence when seeking the true bottom line in a question or statement.",
            ("到底",),
            [
                ("你到底想去哪儿旅游？", "Nǐ dàodǐ xiǎng qù nǎr lǚyóu?", "Where on earth do you want to travel?"),
                ("不管怎么说，他到底来了。", "Bùguǎn zěnme shuō, tā dàodǐ lái le.", "Anyway, he did come in the end."),
            ],
        ),
        gspec(
            "Minimum Threshold: 至少…",
            "至少 + Number / Clause",
            "Sets a lower bound or minimum expectation, often paired with 最多 for upper bounds.",
            ("至少", "最多"),
            [
                ("每天至少应该睡七个小时。", "Měitiān zhìshǎo yīnggāi shuì qī gè xiǎoshí.", "You should sleep at least seven hours every day."),
                ("这个项目至少需要三个月。", "Zhège xiàngmù zhìshǎo xūyào sān gè yuè.", "This project needs at least three months."),
            ],
        ),
        gspec(
            "Unavoidable Action: 不得不…",
            "S + 不得不 + VP",
            "Double negative expressing reluctance or lack of choice under external circumstances.",
            ("不得不", "只好"),
            [
                ("天气太糟，我们不得不取消演出。", "Tiānqì tài zāo, wǒmen bùdébù qǔxiāo yǎnchū.", "The weather was so bad we had to cancel the show."),
                ("为了赶车，他不得不跑起来。", "Wèile gǎnchē, tā bùdébù pǎo qǐlái.", "To catch the bus, he had no choice but to run."),
            ],
        ),
        gspec(
            "Time Sufficiency: 来得及 / 来不及",
            "S + 来得及 / 来不及 + (VP)",
            "Potential-complement pair expressing whether there is enough time left to complete an action.",
            ("来得及", "来不及"),
            [
                ("现在出发还来得及赶上火车。", "Xiànzài chūfā hái láidejí gǎnshàng huǒchē.", "If we leave now, there's still time to catch the train."),
                ("快走吧，再不走就来不及了！", "Kuài zǒu ba, zài bù zǒu jiù láibùjí le!", "Hurry, or we won't make it in time!"),
            ],
        ),
        gspec(
            "Disposal Result: 把 + O + V + 成/在/到",
            "S + 把 + Specific Object + V + 成 / 在 / 到 + Result",
            "Moves a definite object before the verb to emphasize where it ends up or what it transforms into.",
            ("把", "翻译", "整理"),
            [
                ("请把这份文件翻译成中文。", "Qǐng bǎ zhè fèn wénjiàn fānyì chéng Zhōngwén.", "Please translate this document into Chinese."),
                ("他把钥匙放在桌子上就出门了。", "Tā bǎ yàoshi fàng zài zhuōzi shàng jiù chūmén le.", "He put the keys on the table and went out."),
            ],
        ),
        gspec(
            "Passive with Complements: 被 / 让 / 叫",
            "Patient + 被 / 让 / 叫 + (Agent) + V + Complement",
            "In passive sentences, the verb must carry an aspect marker or complement showing the outcome on the affected object.",
            ("被", "弄", "批评"),
            [
                ("我的自行车被人骑走了。", "Wǒ de zìxíngchē bèi rén qízǒu le.", "My bicycle was ridden away by someone."),
                ("那张照片让风吹到地上了。", "Nà zhāng zhàopiàn ràng fēng chuīdào dìshàng le.", "That photo was blown to the ground by the wind."),
            ],
        ),
        gspec(
            "Inchoative & Evaluative: V + 起来",
            "V + 起来 (start doing) / Adj + 起来 (seem)",
            "Signals either the start of an action, gathering together, or how something appears when judged by a sense or criterion.",
            ("起来", "看起来", "想起来"),
            [
                ("听了这个笑话，大家都笑了起来。", "Tīng le zhège xiàohua, dàjiā dōu xiào le qǐlái.", "Hearing the joke, everyone started laughing."),
                ("这道菜看起来很不错。", "Zhè dào cài kàn qǐlái hěn búcuò.", "This dish looks pretty good."),
            ],
        ),
        gspec(
            "Continuation: V + 下去",
            "V + 下去 / 坚持下去",
            "Marks continuation of an ongoing action or state into the future, often with perseverance.",
            ("下去", "坚持", "继续"),
            [
                ("只要坚持下去，一定会成功。", "Zhǐyào jiānchí xiàqù, yídìng huì chénggōng.", "As long as you keep going, you will surely succeed."),
                ("天气太热了，我实在待不下去了。", "Tiānqì tài rè le, wǒ shízài dāi bú xiàqù le.", "It's too hot; I really can't stay any longer."),
            ],
        ),
        gspec(
            "Emergence & Recognition: V + 出来",
            "V + 出来 / 认出来 / 看不出来",
            "Indicates bringing something into visibility, producing a result, or identifying a quality through perception.",
            ("出来", "认", "区别"),
            [
                ("你听得出来他是哪儿人吗？", "Nǐ tīng de chūlái tā shì nǎr rén ma?", "Can you tell by listening where he is from?"),
                ("他很快把答案算出来了。", "Tā hěn kuài bǎ dá'àn suàn chūlái le.", "He quickly worked out the answer."),
            ],
        ),
        gspec(
            "Inclusion & Exclusion: 除了…以外",
            "除了 + Item + (以外), S + 还 / 也 / 都 + VP",
            "With 还/也 it means 'in addition to'; with 都 it means 'except for'. Context and the adverb clarify inclusion vs. exclusion.",
            ("除了", "以外"),
            [
                ("除了英语以外，她还会说法语。", "Chúle Yīngyǔ yǐwài, tā hái huì shuō Fǎyǔ.", "Besides English, she also speaks French."),
                ("除了小王，大家都参加了活动。", "Chúle Xiǎo Wáng, dàjiā dōu cānjiā le huódòng.", "Except for Xiao Wang, everyone joined the activity."),
            ],
        ),
        gspec(
            "Balanced Traits: 既…又…",
            "S + 既 + Adj/VP A + 又 + Adj/VP B",
            "Presents two equally weighted, complementary qualities or actions simultaneously without one overshadowing the other.",
            ("既", "又"),
            [
                ("这个公园既安静又漂亮。", "Zhège gōngyuán jì ānjìng yòu piàoliang.", "This park is both quiet and beautiful."),
                ("我们既要学习知识，又要锻炼身体。", "Wǒmen jì yào xuéxí zhīshi, yòu yào duànliàn shēntǐ.", "We must both study knowledge and exercise our bodies."),
            ],
        ),
        gspec(
            "Extreme Emphasis: 连…也 / 都…",
            "连 + Surprising Item + 也 / 都 + VP",
            "Highlights an extreme or surprising example to imply that all lesser cases must also hold true.",
            ("连", "甚至"),
            [
                ("他忙得连饭都没时间吃。", "Tā máng de lián fàn dōu méi shíjiān chī.", "He's so busy he doesn't even have time to eat."),
                ("连小孩子都懂这个道理。", "Lián xiǎo háizi dōu dǒng zhège dàolǐ.", "Even little children understand this principle."),
            ],
        ),
        gspec(
            "Escalation: 甚至…",
            "Clause A, 甚至 + Extreme Case",
            "Adds an item that pushes a description or trend beyond normal expectation.",
            ("甚至",),
            [
                ("她很喜欢音乐，甚至自己写歌。", "Tā hěn xǐhuan yīnyuè, shènzhì zìjǐ xiě gē.", "She loves music—she even writes her own songs."),
                ("他有时忙到半夜，甚至周末也加班。", "Tā yǒushí máng dào bànyè, shènzhì zhōumò yě jiābān.", "Sometimes he works until midnight and even works overtime on weekends."),
            ],
        ),
        gspec(
            "Softened Contrast: 不过…",
            "Clause A, 不过 + Qualification",
            "Introduces a mild caveat or softening turn after a positive or general statement, gentler than 但是.",
            ("不过", "只是"),
            [
                ("这件衣服很漂亮，不过稍微有点贵。", "Zhè jiàn yīfu hěn piàoliang, búguò shāowēi yǒudiǎn guì.", "This outfit is lovely, though it's slightly pricey."),
                ("他性格不错，不过有时太固执了。", "Tā xìnggé búcuò, búguò yǒushí tài gùzhí le.", "He has a good personality, though sometimes he's too stubborn."),
            ],
        ),
        gspec(
            "Negative Consequence: 否则…",
            "Imperative / Recommendation, 否则 + Undesired Result",
            "Means 'otherwise' and warns of the consequence if the recommended action is not taken.",
            ("否则", "不然"),
            [
                ("你要多穿衣服，否则会感冒的。", "Nǐ yào duō chuān yīfu, fǒuzé huì gǎnmào de.", "Put on more clothes, or you'll catch a cold."),
                ("赶紧提交报告，否则就赶不上截止时间了。", "Gǎnjǐn tíjiāo bàogào, fǒuzé jiù gǎnbushàng jiézhǐ shíjiān le.", "Submit the report quickly; otherwise you'll miss the deadline."),
            ],
        ),
        gspec(
            "Sequential Reaction: 于是…",
            "Situation A, 于是 + Resulting Action B",
            "Links an event to the immediate action taken in response, common in narrative prose.",
            ("于是", "结果"),
            [
                ("外面开始下雨，于是我们回了家。", "Wàimiàn kāishǐ xiàyǔ, yúshì wǒmen huí le jiā.", "It started raining outside, so we went home."),
                ("他发现钥匙忘带了，于是给室友打电话。", "Tā fāxiàn yàoshi wàng dài le, yúshì gěi shìyǒu dǎ diànhuà.", "He realized he forgot his keys, so he called his roommate."),
            ],
        ),
        gspec(
            "Confirmed Expectation: 果然…",
            "Prediction / Rumor, 果然 + Matching Outcome",
            "Confirms that events unfolded just as expected or previously stated.",
            ("果然", "确实"),
            [
                ("天气预报说会下雪，今天果然下了。", "Tiānqì yùbào shuō huì xiàxuě, jīntiān guǒrán xià le.", "The forecast said it would snow, and sure enough it did."),
                ("你推荐的书果然非常精彩。", "Nǐ tuījiàn de shū guǒrán fēicháng jīngcǎi.", "The book you recommended is indeed terrific."),
            ],
        ),
        gspec(
            "Mild Degree: 稍微…一点儿",
            "S + 稍微 + Adj / VP + 一点儿",
            "Softens requests, criticism, or adjustments by indicating a small degree of change.",
            ("稍微", "稍微"),
            [
                ("请稍微说慢一点儿，我记笔记。", "Qǐng shāowēi shuō màn yìdiǎnr, wǒ jì bǐjì.", "Please speak a little slower so I can take notes."),
                ("这个汤稍微咸了一点儿。", "Zhège tāng shāowēi xián le yìdiǎnr.", "This soup is just a bit salty."),
            ],
        ),
        gspec(
            "Treating / Taking As: 以…为…",
            "以 + A + 为 + B (目标 / 中心 / 例)",
            "Formal construction meaning 'take A as B' or 'base on A', indispensable in essays and workplace Chinese.",
            ("以", "标准", "目标"),
            [
                ("我们公司以质量为第一标准。", "Wǒmen gōngsī yǐ zhìliàng wéi dì-yī biāozhǔn.", "Our company takes quality as its top standard."),
                ("学习语言应该以交流为目的。", "Xuéxí yǔyán yīnggāi yǐ jiāoliú wéi mùdì.", "Language study should take communication as its goal."),
            ],
        ),
        gspec(
            "Correlative Escalation: 不但…而且…",
            "不但 + Clause A, 而且 / 还 + Clause B",
            "Builds from a baseline point to a stronger or more impressive second point; often reinforced with 更 or 也.",
            ("不但", "而且", "并且"),
            [
                ("他不但会弹钢琴，而且还会作曲。", "Tā búdàn huì tán gāngqín, érqiě hái huì zuòqǔ.", "Not only can he play piano, he can also compose."),
                ("保护环境不但靠政府，而且靠每个人。", "Bǎohù huánjìng búdàn kào zhèngfǔ, érqiě kào měi gè rén.", "Protecting the environment relies not just on government, but on everyone."),
            ],
        ),
        gspec(
            "Proportional Growth: 越…越…",
            "S + 越 + A + 越 + B",
            "Expresses parallel increase or intensification between two states or actions.",
            ("越来越", "越"),
            [
                ("汉语越学越有意思。", "Hànyǔ yuè xué yuè yǒu yìsi.", "The more you study Chinese, the more interesting it gets."),
                ("雨越下越大，视线模糊了。", "Yǔ yuè xià yuè dà, shìxiàn móhú le.", "The rain grew heavier and heavier, blurring visibility."),
            ],
        ),
        gspec(
            "Immediate Sequence: 一…就…",
            "S + 一 + Action A, 就 + Action B",
            "Shows two actions occurring back-to-back with no delay, or a habitual trigger-response.",
            ("就", "立刻", "马上"),
            [
                ("他一回家就打开了电脑。", "Tā yì huíjiā jiù dǎkāi le diànnǎo.", "As soon as he got home, he turned on the computer."),
                ("我一紧张就容易忘词。", "Wǒ yì jǐnzhāng jiù róngyì wàngcí.", "Whenever I get nervous, I tend to forget my words."),
            ],
        ),
        gspec(
            "Advisory Modal: 最好…",
            "S + 最好 + (还是) + VP",
            "Offers firm yet polite advice meaning 'had better', softer than 必须.",
            ("最好", "建议", "应该"),
            [
                ("高峰期最好提前出门。", "Gāofēngqī zuìhǎo tíqián chūmén.", "During rush hour you'd better head out early."),
                ("签合同之前最好再仔细检查一遍。", "Qiān hétong zhīqián zuìhǎo zài zǐxì jiǎnchá yíbiàn.", "Before signing the contract, it's best to check it carefully again."),
            ],
        ),
    ],
    5: [
        gspec(
            "Resolute Preference: 宁可…也不…",
            "S + 宁可 + Unpleasant A, 也(不) + B",
            "Shows a speaker's willingness to endure an unfavorable option rather than accept an even worse alternative.",
            ("宁可", "宁愿"),
            [
                ("我宁可走回家，也不愿意坐拥挤的地铁。", "Wǒ nìngkě zǒu huíjiā, yě bú yuànyì zuò yōngjǐ de dìtiě.", "I'd rather walk home than ride the crowded subway."),
                ("他宁可多花钱，也要买质量好的。", "Tā nìngkě duō huā qián, yě yào mǎi zhìliàng hǎo de.", "He'd rather spend more money to buy better quality."),
            ],
        ),
        gspec(
            "Comparative Choice: 与其…不如…",
            "与其 + Option A, 不如 + Option B",
            "Evaluates two realistic alternatives and recommends the second as clearly wiser or more practical.",
            ("与其", "不如"),
            [
                ("与其抱怨，不如早点想办法。", "Yǔqí bàoyuàn, bùrú zǎodiǎn xiǎng bànfǎ.", "Rather than complaining, it's better to think of a solution early."),
                ("与其在家看手机，不如出去散步。", "Yǔqí zài jiā kàn shǒujī, bùrú chūqù sànbù.", "Instead of scrolling at home, it's better to go out for a walk."),
            ],
        ),
        gspec(
            "Trigger Threshold: 一旦…就…",
            "一旦 + Condition / Turning Point, S + 就 + Outcome",
            "Marks a decisive tipping point or sudden trigger whose consequence follows swiftly or irreversibly.",
            ("一旦",),
            [
                ("一旦养成坏习惯，就很难改掉。", "Yídàn yǎngchéng huài xíguàn, jiù hěn nán gǎidiào.", "Once a bad habit forms, it is very hard to break."),
                ("一旦有机会，我一定去参观。", "Yídàn yǒu jīhuì, wǒ yídìng qù cānguān.", "Once I get the chance, I will definitely visit."),
            ],
        ),
        gspec(
            "Universal Quantification: 凡是…都…",
            "凡是 + Category, 都 + Predicate",
            "Covers every single member of a defined category without exception, common in policies and formal speech.",
            ("凡是",),
            [
                ("凡是报名的同学，都可以参加讲座。", "Fánshì bàomíng de tóngxué, dōu kěyǐ cānjiā jiǎngzuò.", "Every student who registers may attend the lecture."),
                ("凡是涉及隐私的信息，都必须保密。", "Fánshì shèjí yǐnsī de xìnxī, dōu bìxū bǎomì.", "All information involving privacy must remain confidential."),
            ],
        ),
        gspec(
            "Preventive Clause: 免得 / 以免",
            "Recommended Action, 免得 / 以免 + Undesired Outcome",
            "Introduces an undesirable event to avoid; 以免 is slightly more formal and written than 免得.",
            ("免得", "以免"),
            [
                ("把地址写下来，免得走丢了。", "Bǎ dìzhǐ xiě xiàlái, miǎnde zǒudiū le.", "Write down the address so you don't get lost."),
                ("请提前备份数据，以免意外丢失。", "Qǐng tíqián bèifèn shùjù, yǐmiǎn yìwài diūshī.", "Please back up your data beforehand to avoid accidental loss."),
            ],
        ),
        gspec(
            "Degree Resulting In: 以至于…",
            "Cause / Extreme State, 以至于 + Consequence",
            "Highlights that a situation reached such a degree that it produced an unintended or extreme result.",
            ("以至于", "至于"),
            [
                ("他工作太投入，以至于忘了吃午饭。", "Tā gōngzuò tài tóurù, yǐzhìyú wàng le chī wǔfàn.", "He was so absorbed in work that he forgot lunch."),
                ("声音小得以至于后排完全听不见。", "Shēngyīn xiǎo de yǐzhìyú hòupái wánquán tīngbújiàn.", "The voice was so quiet that the back row couldn't hear at all."),
            ],
        ),
        gspec(
            "Cautious Doubt: 未必…",
            "S + 未必 + VP / Adj",
            "Politely questions an assumption, meaning 'not necessarily'—more nuanced than 一定不.",
            ("未必",),
            [
                ("贵的东西未必是最适合你的。", "Guì de dōngxi wèibì shì zuì shìhé nǐ de.", "Expensive things aren't necessarily the best fit for you."),
                ("他虽然没说话，未必不同意。", "Tā suīrán méi shuōhuà, wèibì bù tóngyì.", "Even though he didn't speak, he doesn't necessarily disagree."),
            ],
        ),
        gspec(
            "Conceding Bottom Line: 毕竟…",
            "毕竟 + Fundamental Reason, Conclusion",
            "Points to an undeniable, decisive fact that justifies tolerance, perspective, or a final judgment.",
            ("毕竟",),
            [
                ("别太责怪他，毕竟他还是个孩子。", "Bié tài zéguài tā, bìjìng tā háishi gè háizi.", "Don't blame him too harshly; after all, he's still a child."),
                ("方案虽然有瑕疵，毕竟解决了核心问题。", "Fāng'àn suīrán yǒu xiácī, bìjìng jiějué le héxīn wèntí.", "Though flawed, the plan did solve the core problem after all."),
            ],
        ),
        gspec(
            "Emphatic Rhetoric: 岂不是…",
            "Condition / Fact, (那) 岂不是 + Clause？",
            "Formal rhetorical marker meaning 'wouldn't that simply be...?' to expose an absurd conclusion.",
            ("岂", "难道"),
            [
                ("如果不改正错误，那岂不是越来越糟？", "Rúguǒ bù gǎizhèng cuòwù, nà qǐ bú shì yuèláiyuè zāo?", "If we don't correct the mistake, won't it just get worse?"),
                ("明知危险还去做，岂不是自找麻烦？", "Míngzhī wēixiǎn hái qù zuò, qǐ bú shì zìzhǎo máfan?", "Doing it despite knowing the risk—isn't that asking for trouble?"),
            ],
        ),
        gspec(
            "Formal Verbalizer: 加以 + V",
            "对 / 把 + O + 加以 + Disyllabic Verb",
            "Elevates verbs like 改进, 保护, or 说明 into formal written register.",
            ("加以", "改进", "保护"),
            [
                ("对于新政策，需要进一步加以说明。", "Duìyú xīn zhèngcè, xūyào jìnyíbù jiāyǐ shuōmíng.", "The new policy needs to be further explained."),
                ("这些问题必须尽快加以解决。", "Zhèxiē wèntí bìxū jǐnkuài jiāyǐ jiějué.", "These issues must be resolved as quickly as possible."),
            ],
        ),
        gspec(
            "Formal Consideration: 鉴于…",
            "鉴于 + Fact / Situation, Policy / Action",
            "Introduces an objective background fact motivating an official decision or recommendation.",
            ("鉴于", "考虑"),
            [
                ("鉴于天气恶劣，比赛改为室内举行。", "Jiànyú tiānqì èliè, bǐsài gǎiwéi shìnèi jǔxíng.", "In view of the severe weather, the match moved indoors."),
                ("鉴于目前进度，我们决定增加人手。", "Jiànyú mùqián jìndù, wǒmen juédìng zēngjiā rénshǒu.", "Given current progress, we decided to add staff."),
            ],
        ),
        gspec(
            "Wrap-Up Connector: 总而言之",
            "总而言之，Summary Clause",
            "Signals a decisive concluding summary at the end of a paragraph, presentation, or essay.",
            ("总而言之", "总之", "总结"),
            [
                ("总而言之，早睡早起对身体有益。", "Zǒng'éryánzhī, zǎoshuì zǎoqǐ duì shēntǐ yǒuyì.", "In short, going to bed and waking early benefits your health."),
                ("总而言之，团队合作是成功的关键。", "Zǒng'éryánzhī, tuánduì hézuò shì chénggōng de guānjiàn.", "In a word, teamwork is the key to success."),
            ],
        ),
        gspec(
            "Seizing the Moment: 趁…",
            "趁 + Time Window / Opportunity, S + VP",
            "Emphasizes acting swiftly while favorable conditions still last.",
            ("趁", "趁着"),
            [
                ("趁年轻多出去看看世界吧。", "Chèn niánqīng duō chūqù kànkan shìjiè ba.", "While you're young, go out and see more of the world."),
                ("趁着天气晴朗，我们把被子晒一下。", "Chènzhe tiānqì qínglǎng, wǒmen bǎ bèizi shài yíxià.", "While it's sunny, let's air out the quilts."),
            ],
        ),
        gspec(
            "Basis & Evidence: 凭…",
            "凭 + Qualification / Evidence / Instinct, S + VP",
            "Indicates relying on a credential, concrete proof, or personal intuition to accomplish or judge something.",
            ("凭", "凭证"),
            [
                ("请凭身份证进入大楼。", "Qǐng píng shēnfènzhèng jìnrù dàlóu.", "Please enter the building with your ID card."),
                ("他凭着努力获得了奖学金。", "Tā píngzhe nǔlì huòdé le jiǎngxuéjīn.", "Through hard work, he earned the scholarship."),
            ],
        ),
        gspec(
            "Targeted Focus: 针对…",
            "针对 + Specific Issue / Audience, S + VP",
            "Narrows an action, strategy, or criticism precisely toward a defined problem or demographic.",
            ("针对", "面对"),
            [
                ("针对客户意见，我们调整了设计方案。", "Zhēnduì kèhù yìjiàn, wǒmen tiáozhěng le shèjì fāng'àn.", "In response to client feedback, we adjusted the design."),
                ("这份课程专门针对中级学习者。", "Zhè fèn kèchéng zhuānmén zhēnduì zhōngjí xuéxízhě.", "This course is tailored specifically for intermediate learners."),
            ],
        ),
        gspec(
            "Central Topic: 围绕…",
            "围绕 + Core Theme, S + VP",
            "Frames discussion, planning, or research that orbits around one central theme.",
            ("围绕", "主题"),
            [
                ("大家围绕环境保护展开了热烈讨论。", "Dàjiā wéirào huánjìng bǎohù zhǎnkāi le rèliè tǎolùn.", "Everyone held a lively discussion centered on environmental protection."),
                ("整篇文章围绕诚信这个主题。", "Zhěng piān wénzhāng wéirào chéngxìn zhège zhǔtí.", "The whole essay revolves around the theme of integrity."),
            ],
        ),
        gspec(
            "Source Attribution: 据…",
            "据 + Source (报道 / 了解 / 统计), Clause",
            "Concise journalistic and formal preposition citing data, reports, or informants.",
            ("据", "报道", "统计"),
            [
                ("据报道，今年旅游人数创新高。", "Jù bàodào, jīnnián lǚyóu rénshù chuàng xīngāo.", "According to reports, tourist numbers hit a record high this year."),
                ("据我了解，他下周就要回国了。", "Jù wǒ liǎojiě, tā xiàzhōu jiù yào huíguó le.", "As far as I know, he returns home next week."),
            ],
        ),
        gspec(
            "Drawn Inference: 可见…",
            "Evidence, 可见 + Conclusion",
            "Connects observed facts to a clear logical inference meaning 'thus it can be seen that...'.",
            ("可见", "说明"),
            [
                ("他每天练习两小时，可见非常热爱书法。", "Tā měitiān liànxí liǎng xiǎoshí, kějiàn fēicháng rè'ài shūfǎ.", "He practices two hours daily; clearly he loves calligraphy."),
                ("会议延迟了三次，可见问题很棘手。", "Huìyì yánchí le sān cì, kějiàn wèntí hěn jíshǒu.", "The meeting was delayed three times, showing the issue is tricky."),
            ],
        ),
        gspec(
            "Aha Explanation: 难怪…",
            "难怪 + Outcome (that previously puzzled the speaker)",
            "Signals sudden understanding that makes an earlier observation completely unsurprising.",
            ("难怪",),
            [
                ("原来他熬夜了，难怪今天这么困。", "Yuánlái tā áoyè le, nánguài jīntiān zhème kùn.", "So he stayed up late—no wonder he's so sleepy today."),
                ("难怪没人接电话，原来今天放假。", "Nánguài méi rén jiē diànhuà, yuánlái jīntiān fàngjià.", "No wonder nobody answered; today's a holiday."),
            ],
        ),
        gspec(
            "Fortunate Relief: 幸亏…",
            "幸亏 + Saving Factor, 否则 / 不然 + Risk Avoided",
            "Expresses relief that a favorable circumstance prevented a negative outcome.",
            ("幸亏", "多亏"),
            [
                ("幸亏带了伞，不然就被淋湿了。", "Xìngkuī dài le sǎn, bùrán jiù bèi línshī le.", "Luckily I brought an umbrella, or I would have been soaked."),
                ("幸亏有你帮忙，我们才按时完工。", "Xìngkuī yǒu nǐ bāngmáng, wǒmen cái ànshí wángōng.", "Thankfully with your help, we finished on schedule."),
            ],
        ),
        gspec(
            "Low-Probability Contingency: 万一…",
            "万一 + Unlikely Adverse Event, (就) + Contingency",
            "Prepares for a slim, usually unwanted possibility ('just in case / what if').",
            ("万一", "一旦"),
            [
                ("万一赶不上末班车，我就叫出租车。", "Wànyī gǎnbushàng mòbānchē, wǒ jiù jiào chūzūchē.", "Just in case I miss the last bus, I'll call a taxi."),
                ("多带点现金，万一刷卡失败呢。", "Duō dài diǎn xiànjīn, wànyī shuākǎ shībài ne.", "Bring extra cash in case card payment fails."),
            ],
        ),
        gspec(
            "Perverse Timing: 偏偏…",
            "S + 偏偏 + Contrary Event",
            "Conveys frustration or irony that events went stubbornly opposite to what was expected or hoped.",
            ("偏偏",),
            [
                ("我忘了带伞，偏偏今天下大雨。", "Wǒ wàng le dài sǎn, piānpiān jīntiān xià dàyǔ.", "I forgot my umbrella, and of all days it poured today."),
                ("越急着出门，钥匙偏偏找不到。", "Yuè jízhe chūmén, yàoshi piānpiān zhǎobúdào.", "The more rushed I am, the more the keys refuse to turn up."),
            ],
        ),
        gspec(
            "Vivid Exaggeration: 简直…",
            "S + 简直 + Hyperbolic Predicate",
            "Intensifies an impression to mean 'simply / practically / downright', conveying amazement or exasperation.",
            ("简直",),
            [
                ("今天的景色简直像一幅画。", "Jīntiān de jǐngsè jiǎnzhí xiàng yì fú huà.", "Today's scenery looks practically like a painting."),
                ("他连续加班一周，简直累坏了。", "Tā liánxù jiābān yì zhōu, jiǎnzhí lèihuài le.", "He worked overtime all week and is completely exhausted."),
            ],
        ),
        gspec(
            "Questioning Necessity: 何必…",
            "(S) + 何必 + VP (呢)?",
            "Gently persuades someone that an action is unnecessary or over-the-top ('why bother...?').",
            ("何必",),
            [
                ("这么小的事，何必生气呢？", "Zhème xiǎo de shì, hébì shēngqì ne?", "Over such a small matter, why get angry?"),
                ("能坐地铁去，何必开车堵在路上呢？", "Néng zuò dìtiě qù, hébì kāichē dǔ zài lùshàng ne?", "If you can take the subway, why sit in traffic?"),
            ],
        ),
        gspec(
            "Hard-Won Achievement: 好不容易…",
            "S + 好不容易 + 才 + VP",
            "Emphasizes the great effort or difficulty required before finally accomplishing something.",
            ("好不容易", "终于"),
            [
                ("我们好不容易才抢到两张演唱会门票。", "Wǒmen hǎobùróngyì cái qiǎngdào liǎng zhāng yǎnchànghuì ménpiào.", "It took a ton of effort to snag two concert tickets."),
                ("她好不容易才劝他改变主意。", "Tā hǎobùróngyì cái quàn tā gǎibiàn zhǔyi.", "She barely managed to persuade him to change his mind."),
            ],
        ),
        gspec(
            "Focused Reason: 之所以…是因为…",
            "S + 之所以 + Result, 是因为 + Reason",
            "Reverses normal cause-effect order to spotlight the result first and then reveal its true underlying reason.",
            ("之所以", "因为"),
            [
                ("他之所以进步快，是因为每天复盘。", "Tā zhīsuǒyǐ jìnbù kuài, shì yīnwèi měitiān fùpán.", "The reason he improves fast is that he reviews daily."),
                ("活动之所以成功，是因为准备充分。", "Huódòng zhīsuǒyǐ chénggōng, shì yīnwèi zhǔnbèi chōngfèn.", "The event succeeded because preparations were thorough."),
            ],
        ),
        gspec(
            "Sharp Reversal: 不但不…反而…",
            "S + 不但不 + Expected A, 反而 + Opposite B",
            "Highlights an outcome that moved completely contrary to expectations—even reversing direction.",
            ("反而", "不但"),
            [
                ("解释之后，误会不但没消除，反而更深了。", "Jiěshì zhīhòu, wùhuì búdàn méi xiāochú, fǎn'ér gèng shēn le.", "After explaining, the misunderstanding deepened instead of clearing up."),
                ("雨不但没停，反而下得更大了。", "Yǔ búdàn méi tíng, fǎn'ér xià de gèng dà le.", "Not only did the rain not stop, it actually poured harder."),
            ],
        ),
        gspec(
            "Simultaneous Actions: 一面…一面…",
            "S + 一面 + VP A, 一面 + VP B",
            "Written-leaning counterpart to 一边…一边…, describing two actions performed simultaneously.",
            ("一面", "同时"),
            [
                ("他一面记笔记，一面思考问题。", "Tā yímiàn jì bǐjì, yímiàn sīkǎo wèntí.", "He took notes while thinking through the problem."),
                ("她一面微笑，一面向大家挥手。", "Tā yímiàn wēixiào, yímiàn xiàng dàjiā huīshǒu.", "She smiled as she waved to everyone."),
            ],
        ),
        gspec(
            "Willing Sacrifice: 宁愿…也要…",
            "S + 宁愿 + Cost, 也要 + Principle / Goal",
            "Expresses determination to bear a cost or inconvenience to uphold a goal or value.",
            ("宁愿", "宁可"),
            [
                ("他宁愿晚睡一会儿，也要把作业写完。", "Tā nìngyuàn wǎn shuì yíhuìr, yě yào bǎ zuòyè xiěwán.", "He'd rather stay up a bit late to finish his homework."),
                ("我们宁愿慢一点，也要确保安全。", "Wǒmen nìngyuàn màn yìdiǎn, yě yào quèbǎo ānquán.", "We'd rather go slower and ensure safety."),
            ],
        ),
        gspec(
            "Extreme Concession: 哪怕…也…",
            "哪怕 + Extreme Scenario, S + 也 + VP",
            "Colloquial yet vivid concessive marker stronger in emotional determination than 即使.",
            ("哪怕",),
            [
                ("哪怕只有一点希望，我们也要试一试。", "Nǎpà zhǐyǒu yìdiǎn xīwàng, wǒmen yě yào shì yí shì.", "Even if there's only a tiny hope, we'll still try."),
                ("哪怕路途遥远，他也会赶回来。", "Nǎpà lùtú yáoyuǎn, tā yě huì gǎn huílái.", "Even if the journey is far, he'll rush back."),
            ],
        ),
        gspec(
            "Strict Exclusion: 除非…否则…",
            "除非 + Sole Exception, 否则 / 不然 + Default Outcome",
            "Marks the single exception that can prevent the otherwise inevitable consequence.",
            ("除非", "否则"),
            [
                ("除非下大雪，否则运动会照常举行。", "Chúfēi xià dàxuě, fǒuzé yùndònghuì zhàocháng jǔxíng.", "Unless it snows heavily, the sports meet runs as usual."),
                ("除非亲自去体验，否则很难理解。", "Chúfēi qīnzì qù tǐyàn, fǒuzé hěn nán lǐjiě.", "Unless you experience it yourself, it's hard to understand."),
            ],
        ),
        gspec(
            "Open Alternatives: 不管…还是…",
            "不管 + A 还是 B, S + 都 + VP",
            "Slightly more conversational than 无论, sweeping across binary or open choices.",
            ("不管",),
            [
                ("不管成功还是失败，过程都很宝贵。", "Bùguǎn chénggōng háishi shībài, guòchéng dōu hěn bǎoguì.", "Whether you succeed or fail, the process is valuable."),
                ("不管谁来问，你都要如实回答。", "Bùguǎn shéi lái wèn, nǐ dōu yào rúshí huídá.", "No matter who asks, answer truthfully."),
            ],
        ),
        gspec(
            "Starting Standpoint: 从…出发",
            "从 + Principle / Angle + 出发, S + VP",
            "Signals the foundational standpoint from which an analysis, policy, or decision proceeds.",
            ("出发", "角度"),
            [
                ("我们要从实际情况出发制定目标。", "Wǒmen yào cóng shíjì qíngkuàng chūfā zhìdìng mùbiāo.", "We should set goals starting from actual conditions."),
                ("从长远利益出发，合作更有利。", "Cóng chángyuǎn lìyì chūfā, hézuò gèng yǒulì.", "From a long-term perspective, cooperation is more beneficial."),
            ],
        ),
        gspec(
            "Layered Foundation: 在…的基础上",
            "在 + Prior Achievement + 的基础上, S + VP",
            "Builds a new stage explicitly atop an established baseline or earlier result.",
            ("基础",),
            [
                ("在调研的基础上，团队提出了新方案。", "Zài diàoyán de jīchǔ shàng, tuánduì tíchū le xīn fāng'àn.", "Building on field research, the team proposed a new plan."),
                ("在原有基础上，我们进一步优化了界面。", "Zài yuányǒu jīchǔ shàng, wǒmen jìnyíbù yōuhuà le jièmiàn.", "On the existing foundation, we further optimized the interface."),
            ],
        ),
        gspec(
            "Formal Perspective: 对…而言",
            "对 + Entity + 而言, Evaluation",
            "Concise written equivalent of 对于…来说, favored in essays, journalism, and formal presentations.",
            ("而言",),
            [
                ("对初学者而言，阅读分级材料最有效。", "Duì chūxuézhě éryán, yuèdú fēnjí cáiliào zuì yǒuxiào.", "For beginners, reading graded materials is most effective."),
                ("对企业而言，人才是最核心的资源。", "Duì qǐyè éryán, réncái shì zuì héxīn de zīyuán.", "For enterprises, talent is the core resource."),
            ],
        ),
        gspec(
            "Formal Causatives: 使 / 令 / 让",
            "Cause / Event + 使 / 令 + Object + Adj / VP",
            "使 and 令 replace spoken 让 in written prose to link an abstract cause to a psychological or structural effect.",
            ("使", "令", "导致"),
            [
                ("这次经历使他对人生有了新的认识。", "Zhè cì jīnglì shǐ tā duì rénshēng yǒu le xīn de rènshi.", "This experience gave him a new perspective on life."),
                ("消息传开后，令人感到非常振奋。", "Xiāoxi chuánkāi hòu, lìng rén gǎndào fēicháng zhènfèn.", "When the news spread, it left people deeply encouraged."),
            ],
        ),
        gspec(
            "Nominalizing Marker: 所 + V + 的",
            "S + 所 + V + (的 + N)",
            "Turns a verb phrase into a compact noun modifier referring to 'that which S does', raising discourse register.",
            ("所", "所谓"),
            [
                ("这是我所见过的最壮观的瀑布。", "Zhè shì wǒ suǒ jiànguo de zuì zhuàngguān de pùbù.", "This is the most magnificent waterfall I've ever seen."),
                ("你所提到的建议非常实用。", "Nǐ suǒ tídào de jiànyì fēicháng shíyòng.", "The suggestion you mentioned is very practical."),
            ],
        ),
        gspec(
            "Capacity Complements: V + 得了 / 不了",
            "V + 得了 (can handle) / V + 不了 (cannot)",
            "Evaluates practical capacity, tolerance, or feasibility of completing an action.",
            ("不了", "得了"),
            [
                ("这么多行李，一个人根本拿不了。", "Zhème duō xíngli, yígè rén gēnběn nábùliǎo.", "With so much luggage, one person simply can't carry it."),
                ("这么重的任务，我们按时完成得了吗？", "Zhème zhòng de rènwu, wǒmen ànshí wánchéngdeliǎo ma?", "Can we finish such a heavy task on time?"),
            ],
        ),
        gspec(
            "Affordability & Worth: V + 得起 / 不起",
            "V + 得起 / V + 不起 + Object",
            "Covers both financial affordability (买得起) and emotional or social endurance (承受得起 / 看得起).",
            ("得起", "不起"),
            [
                ("市中心的房子太贵，普通人买不起。", "Shìzhōngxīn de fángzi tài guì, pǔtōngrén mǎibùqǐ.", "Downtown apartments are too pricey for ordinary buyers."),
                ("他尊重每一位同事，从来不看不起人。", "Tā zūnzhòng měi yí wèi tóngshì, cónglái bú kànbùqǐ rén.", "He respects every colleague and never looks down on anyone."),
            ],
        ),
        gspec(
            "Attainment Complement: V + 上",
            "V + 上 (successfully attach, begin, or attain)",
            "Beyond upward motion, 上 expresses locking onto a target, starting a sustained state, or securing a scarce slot.",
            ("上", "爱上", "考上"),
            [
                ("他终于考上了理想的大学。", "Tā zhōngyú kǎoshàng le lǐxiǎng de dàxué.", "He finally got admitted to his dream university."),
                ("喝过几次之后，我慢慢爱上了乌龙茶。", "Hēguo jǐ cì zhīhòu, wǒ mànmàn àishàng le wūlóngchá.", "After trying it a few times, I gradually fell in love with oolong tea."),
            ],
        ),
        gspec(
            "Stability Complement: V + 住",
            "V + 住 (fix, hold steady, stop firmly)",
            "Marks actions that lock something firmly in place, retain it in memory, or withstand pressure.",
            ("住", "记住", "坚持住"),
            [
                ("请抓住扶手，车马上要开了。", "Qǐng zhuāzhù fúshǒu, chē mǎshàng yào kāi le.", "Please hold the handrail; the vehicle is about to move."),
                ("这个关键公式我终于记住了。", "Zhège guānjiàn gōngshì wǒ zhōngyú jìzhù le.", "I finally memorized this key formula."),
            ],
        ),
        gspec(
            "Primary Emphasis: 以…为主",
            "N / VP + 以 + Core Element + 为主",
            "Describes composition or policy dominated by one main element while allowing secondary ones.",
            ("为主", "主要"),
            [
                ("饮食应该以蔬菜和水果为主。", "Yǐnshí yīnggāi yǐ shūcài hé shuǐguǒ wéizhǔ.", "A diet should be based primarily on vegetables and fruits."),
                ("这次会议以讨论明年预算为主。", "Zhè cì huìyì yǐ tǎolùn míngnián yùsuàn wéizhǔ.", "This meeting focuses mainly on next year's budget."),
            ],
        ),
        gspec(
            "Ultimate Root: 归根到底",
            "归根到底，Core Claim",
            "Cuts through surface factors to identify the single root cause or deciding factor.",
            ("归根到底", "根本"),
            [
                ("语言进步归根到底离不开持续输出。", "Yǔyán jìnbù guīgēndàodǐ líbùkāi chíxù shūchū.", "Ultimately, language progress depends on consistent output."),
                ("这个问题归根到底是沟通不足造成的。", "Zhège wèntí guīgēndàodǐ shì gōutōng bùzú zàochéng de.", "At bottom, this issue stems from insufficient communication."),
            ],
        ),
        gspec(
            "Concurrent Development: 与此同时",
            "Clause A。与此同时，Clause B",
            "Links two significant parallel developments occurring over the same period in news or analytical writing.",
            ("与此同时", "同时"),
            [
                ("线上课程迅速普及；与此同时，线下体验也在升级。", "Xiànshàng kèchéng xùnsù pǔjí; yǔcǐtóngshí, xiànxià tǐyàn yě zài shēngjí.", "Online courses spread rapidly; meanwhile, offline experiences are upgrading."),
                ("公司扩大了市场，与此同时加强了售后。", "Gōngsī kuòdà le shìchǎng, yǔcǐtóngshí jiāqiáng le shòuhòu.", "The company expanded its market while strengthening after-sales service."),
            ],
        ),
        gspec(
            "Overall Assessment: 总的来说",
            "总的来说，Balanced Judgment",
            "Frames a fair macro-level conclusion after weighing minor exceptions or mixed evidence.",
            ("总的", "整体"),
            [
                ("总的来说，这次改革取得了积极成效。", "Zǒng de láishuō, zhè cì gǎigé qǔdé le jījí chéngxiào.", "Overall, this reform has achieved positive results."),
                ("总的来说，今年气候比往年温和一些。", "Zǒng de láishuō, jīnnián qìhòu bǐ wǎngnián wēnhé yìxiē.", "On the whole, this year's climate is milder than usual."),
            ],
        ),
        gspec(
            "Clarifying Rephrase: 换句话说",
            "Statement A，换句话说，Paraphrase B",
            "Restates a dense or technical point in plainer language to ensure listener comprehension.",
            ("换句话说", "也就是说"),
            [
                ("他已经提前完成指标，换句话说，明天可以休息。", "Tā yǐjīng tíqián wánchéng zhǐbiāo, huàn jù huà shuō, míngtiān kěyǐ xiūxi.", "He met his quota early; in other words, he can rest tomorrow."),
                ("预算收紧了，换句话说，必须优先保障核心项目。", "Yùsuàn shōujǐn le, huàn jù huà shuō, bìxū yōuxiān bǎozhàng héxīn xiàngmù.", "The budget tightened—put differently, core projects must come first."),
            ],
        ),
        gspec(
            "Noteworthy Detail: 值得一提的是",
            "值得一提的是，Highlighted Fact",
            "Spotlights an especially revealing detail or positive surprise without interrupting analytical flow.",
            ("值得", "尤其"),
            [
                ("值得一提的是，所有材料都支持离线使用。", "Zhídé yìtí de shì, suǒyǒu cáiliào dōu zhīchí líxiàn shǐyòng.", "It's worth noting that all materials work offline."),
                ("值得一提的是，她的首部作品就获了奖。", "Zhídé yìtí de shì, tā de shǒubù zuòpǐn jiù huò le jiǎng.", "Notably, her very first work won an award."),
            ],
        ),
        gspec(
            "Evidential Deduction: 由此可见",
            "Facts / Data。由此可见，Conclusion",
            "Draws an authoritative conclusion directly from preceding facts or statistics.",
            ("由此可见", "可见"),
            [
                ("复购率持续上升，由此可见用户十分满意。", "Fùgòulǜ chíxù shàngshēng, yóucǐkějiàn yònghù shífēn mǎnyì.", "Repeat purchases keep rising; thus users are clearly satisfied."),
                ("两次实验结果一致，由此可见模型稳定。", "Liǎng cì shíyàn jiéguǒ yízhì, yóucǐkějiàn móxíng wěndìng.", "Both experiments yielded identical results, proving the model is stable."),
            ],
        ),
    ],
    6: [
        gspec(
            "Measured Concession: 固然…但是…",
            "A + 固然 + True Point, 但是 / 然而 + Stronger Point",
            "Acknowledges an undeniable fact politely before advancing the writer's more decisive counterpoint.",
            ("固然",),
            [
                ("速度固然重要，但是质量才是根本。", "Sùdù gùrán zhòngyào, dànshì zhìliàng cái shì gēnběn.", "Speed is admittedly important, yet quality is fundamental."),
                ("这个方法固然省力，却不够精确。", "Zhège fāngfǎ gùrán shěnglì, què búgòu jīngquè.", "Granted this method saves effort, it isn't precise enough."),
            ],
        ),
        gspec(
            "A Fortiori Scaling: 尚且…何况…",
            "Stronger Case + 尚且 + VP, 何况 + Weaker Case (呢)?",
            "If even the more capable or extreme case struggles (or succeeds), the lesser case certainly does even more so.",
            ("尚且", "何况"),
            [
                ("成年人尚且觉得吃力，何况孩子呢？", "Chéngniánrén shàngqiě juéde chīlì, hékuàng háizi ne?", "Even adults find it taxing, let alone children!"),
                ("专家尚且无法断言，何况我们外行。", "Zhuānjiā shàngqiě wúfǎ duànyán, hékuàng wǒmen wàiháng.", "Even experts can't be certain, much less laypeople like us."),
            ],
        ),
        gspec(
            "Formal Reversal: 非但…反而…",
            "S + 非但不 / 没 + A, 反而 + Opposite B",
            "Higher-register sibling of 不但不…反而…, emphasizing an outcome that starkly defies expectation.",
            ("非但", "反而"),
            [
                ("药吃下去后，病情非但没好转，反而加重了。", "Yào chī xiàqù hòu, bìngqíng fēidàn méi hǎozhuǎn, fǎn'ér jiāzhòng le.", "After taking the medicine, the illness worsened instead of improving."),
                ("批评非但没打击他，反而激发了他的斗志。", "Pīpíng fēidàn méi dǎjī tā, fǎn'ér jīfā le tā de dòuzhì.", "Criticism didn't discourage him; rather, it fired up his fighting spirit."),
            ],
        ),
        gspec(
            "Literary Hypothesis: 倘若…便…",
            "倘若 + Hypothetical Premise, 便 + Consequence",
            "Elevated written conditional pairing 倘若 ('suppose / if') with 便 (formal 就).",
            ("倘若", "便"),
            [
                ("倘若错失此次良机，便难再遇。", "Tǎngruò cuòshī cǐ cì liángjī, biàn nán zài yù.", "Should we miss this opportunity, it will be hard to find again."),
                ("倘若双方互信不足，合作便难以长久。", "Tǎngruò shuāngfāng hùxìn bùzú, hézuò biàn nányǐ chángjiǔ.", "If mutual trust is lacking, cooperation won't last."),
            ],
        ),
        gspec(
            "Formal Alternative: 抑或…",
            "Option A，抑或 + Option B？",
            "Polished written conjunction meaning 'or / or else', replacing 还是 in essays and rhetorical prose.",
            ("抑或",),
            [
                ("这究竟是偶然，抑或早有预谋？", "Zhè jiūjìng shì ǒurán, yìhuò zǎo yǒu yùmóu?", "Was this mere coincidence, or premeditated?"),
                ("无论是制度漏洞，抑或执行不力，都需彻查。", "Wúlùn shì zhìdù lòudòng, yìhuò zhíxíng búlì, dōu xū chèchá.", "Whether a systemic flaw or weak enforcement, both require thorough inquiry."),
            ],
        ),
        gspec(
            "Candid Concession: 诚然…",
            "诚然，Conceded Fact，然而 / 但 + Main Argument",
            "Opens a balanced commentary by candidly acknowledging a true point before pivoting.",
            ("诚然",),
            [
                ("诚然，初期投入不小，但长期回报可观。", "Chéngrán, chūqī tóurù bù xiǎo, dàn chángqī huíbào kěguān.", "Admittedly initial costs are substantial, yet long-term returns are strong."),
                ("诚然我们经验尚浅，然而学习速度极快。", "Chéngrán wǒmen jīngyàn shàng qiǎn, rán'ér xuéxí sùdù jí kuài.", "True, our experience is limited; however, we learn extremely fast."),
            ],
        ),
        gspec(
            "Restrained Critique: 未免…",
            "Action / Claim + 未免 + (太) + Adj",
            "Softly criticizes something as 'rather / a bit too...', sounding measured and articulate.",
            ("未免",),
            [
                ("仅凭一次失误就否定他，未免太草率了。", "Jǐn píng yí cì shīwù jiù fǒudìng tā, wèimiǎn tài cǎoshuài le.", "Dismissing him over a single slip is rather hasty."),
                ("这样收费未免过高。", "Zhèyàng shōufèi wèimiǎn guògāo.", "Charging like that is a bit excessive."),
            ],
        ),
        gspec(
            "Superlative Peak: 莫过于…",
            "最 + Adj + 的，莫过于 + Exemplar",
            "Identifies the single unsurpassed example of a quality or feeling ('nothing beats...').",
            ("莫过于",),
            [
                ("人生最宝贵的财富莫过于健康。", "Rénshēng zuì bǎoguì de cáifù mòguòyú jiànkāng.", "Nothing is more precious in life than health."),
                ("最令人欣慰的莫过于看到学生进步。", "Zuì lìng rén xīnwèi de mòguòyú kàndào xuésheng jìnbù.", "Nothing is more gratifying than seeing students improve."),
            ],
        ),
        gspec(
            "Reducing to Essence: 无非…",
            "Topic + 无非 (是) + Simple Explanation",
            "Strips away noise to show a matter is 'nothing more than' one or two straightforward points.",
            ("无非",),
            [
                ("他这么做，无非是想引起关注。", "Tā zhème zuò, wúfēi shì xiǎng yǐnqǐ guānzhù.", "All he wants by doing this is to attract attention."),
                ("矛盾无非来自利益分配不均。", "Máodùn wúfēi láizì lìyì fēnpèi bùjūn.", "The conflict boils down simply to unequal benefit distribution."),
            ],
        ),
        gspec(
            "Natural Tendency: 不免…",
            "Condition, S + 不免 + Feeling / Reaction",
            "Notes an understandable, almost unavoidable reaction—softer than 必然.",
            ("不免",),
            [
                ("初次登台，心里不免有些紧张。", "Chūcì dēngtái, xīnlǐ bùmiǎn yǒuxiē jǐnzhāng.", "Stepping onstage for the first time, one naturally feels nervous."),
                ("长期分离后重逢，不免感慨万千。", "Chángqī fēnlí hòu chóngféng, bùmiǎn gǎnkǎi wànqiān.", "Reuniting after a long separation inevitably stirs deep emotion."),
            ],
        ),
        gspec(
            "Unfortunate Result: 以致…",
            "Flaw / Excess, 以致 + Undesired Consequence",
            "Formal resultative linker almost exclusively introducing an undesirable outcome caused by the first clause.",
            ("以致", "致使"),
            [
                ("消息传递滞后，以致错过了最佳窗口。", "Xiāoxi chuándì zhìhòu, yǐzhì cuòguò le zuìjiā chuāngkǒu.", "Delayed messaging caused us to miss the optimal window."),
                ("过度熬夜，以致免疫力明显下降。", "Guòdù áoyè, yǐzhì miǎnyìlì míngxiǎn xiàjiàng.", "Excessive late nights led to a noticeable drop in immunity."),
            ],
        ),
        gspec(
            "Resulting Enablement: 从而…",
            "Action / Method, 从而 + Positive Result / Effect",
            "Links a deliberate measure to the advantageous outcome it brings about ('thereby').",
            ("从而",),
            [
                ("我们简化了流程，从而大大降低了成本。", "Wǒmen jiǎnhuà le liúchéng, cóng'ér dàdà jiàngdī le chéngběn.", "We streamlined the process, thereby cutting costs sharply."),
                ("持续复盘，从而避免重复犯错。", "Chíxù fùpán, cóng'ér bìmiǎn chóngfù fàncuò.", "Review continuously, thereby avoiding repeated mistakes."),
            ],
        ),
        gspec(
            "Next-Level Progression: 进而…",
            "Stage A, 进而 + Deeper Stage B",
            "Moves smoothly from a preliminary step or finding to a higher, subsequent action.",
            ("进而",),
            [
                ("先掌握基础词汇，进而拓展专业表达。", "Xiān zhǎngwò jīchǔ cíhuì, jìn'ér tuòzhǎn zhuānyè biǎodá.", "Master core vocabulary first, then expand into domain expressions."),
                ("数据揭示了趋势，进而引发了政策调整。", "Shùjù jiēshì le qūshì, jìn'ér yǐnfā le zhèngcè tiáozhěng.", "Data revealed the trend and subsequently triggered policy shifts."),
            ],
        ),
        gspec(
            "Direct Opposite: 反之…",
            "Scenario A + Outcome A；反之，Outcome B",
            "Compact discourse pivot meaning 'conversely / on the contrary', ideal for crisp binary contrasts.",
            ("反之",),
            [
                ("保持沟通则误会减少；反之，分歧会扩大。", "Bǎochí gōutōng zé wùhuì jiǎnshǎo; fǎnzhī, fēnqí huì kuòdà.", "Open communication shrinks misunderstandings; conversely, rifts widen."),
                ("准备充分者从容应对；反之则手忙脚乱。", "Zhǔnbèi chōngfèn zhě cóngróng yìngduì; fǎnzhī zé shǒumángjiǎoluàn.", "The well-prepared stay calm; otherwise panic ensues."),
            ],
        ),
        gspec(
            "Hidden Truth: 殊不知…",
            "Common Mistake / Assumption, 殊不知 + Overlooked Fact",
            "Exposes an irony or blind spot that someone completely failed to realize.",
            ("殊不知",),
            [
                ("他以为占了便宜，殊不知早已埋下隐患。", "Tā yǐwéi zhàn le piányi, shūbùzhī zǎoyǐ máixià yǐnhuàn.", "He thought he scored a bargain, little knowing he sowed hidden risks."),
                ("大家一味求快，殊不知慢工出细活。", "Dàjiā yíwèi qiú kuài, shūbùzhī màngōng chū xìhuó.", "Everyone chases speed, forgetting that careful work yields quality."),
            ],
        ),
        gspec(
            "Far Beyond: 岂止…",
            "岂止 + Baseline, (还 / 甚至) + Greater Fact",
            "Rhetorical intensifier asserting that reality far surpasses the modest description just offered.",
            ("岂止",),
            [
                ("他岂止会游泳，还是省队冠军。", "Tā qǐzhǐ huì yóuyǒng, háishi shěngduì guànjūn.", "Far from merely knowing how to swim, he's a provincial champion."),
                ("这次损失岂止资金，更伤及了信誉。", "Zhè cì sǔnshī qǐzhǐ zījīn, gèng shāngjí le xìnyù.", "The loss goes far beyond money—it damaged credibility."),
            ],
        ),
        gspec(
            "Subtle Rhetorical Denial: 何尝…",
            "S + 何尝 + 不 / 没 + VP？",
            "Gentle rhetorical question expressing empathy or quiet agreement ('when have I ever not...?').",
            ("何尝",),
            [
                ("我何尝不想早点回家呢？", "Wǒ hécháng bù xiǎng zǎodiǎn huíjiā ne?", "When have I ever not wanted to go home early?"),
                ("他何尝愿意做出这样的决定？", "Tā hécháng yuànyì zuòchū zhèyàng de juédìng?", "How could he ever wish to make such a decision?"),
            ],
        ),
        gspec(
            "Excessive Frequency: 动辄…",
            "S + 动辄 + Extreme Action / Number",
            "Critically notes how easily or frequently something escalates to an excessive degree.",
            ("动辄",),
            [
                ("那家餐厅动辄排队两小时。", "Nà jiā cāntīng dòngzhé páiduì liǎng xiǎoshí.", "That restaurant routinely draws two-hour queues."),
                ("沟通切忌动辄指责对方。", "Gōutōng qièjì dòngzhé zhǐzé duìfāng.", "Avoid resorting to blame at the slightest friction."),
            ],
        ),
        gspec(
            "Provisional Step: 姑且…",
            "姑且 + Provisional Verb / Acceptance",
            "Marks a temporary assumption or stopgap action adopted for the time being pending verification.",
            ("姑且", "暂且"),
            [
                ("我们姑且按这个假设推进分析。", "Wǒmen gūqiě àn zhège jiǎshè tuījìn fēnxī.", "Let's tentatively proceed with our analysis under this assumption."),
                ("真伪尚待核实，姑且听之。", "Zhēnwěi shàng dài héshí, gūqiě tīng zhī.", "Its truth awaits verification; let's just hear it out for now."),
            ],
        ),
        gspec(
            "Temporary Pause: 暂且…",
            "S + 暂且 + VP (pending later revision)",
            "Defers a final decision or holds an existing arrangement temporarily.",
            ("暂且", "暂时"),
            [
                ("此事暂且搁置，等数据齐全再议。", "Cǐ shì zànqiě gēzhì, děng shùjù qíquán zài yì.", "Let's shelve this for now and revisit once data is complete."),
                ("天色已晚，不如暂且留宿一晚。", "Tiānsè yǐ wǎn, bùrú zànqiě liúsù yì wǎn.", "It's getting dark; why not stay overnight for now?"),
            ],
        ),
        gspec(
            "Decisive Pivot: 索性…",
            "Constraint, S + 索性 + Decisive Action",
            "Expresses making a clean, bold call ('might as well just...') after hesitation or complication.",
            ("索性", "干脆"),
            [
                ("既然雨停不了，我们索性改天再爬山。", "Jìrán yǔ tíngbùliǎo, wǒmen suǒxìng gǎitiān zài páshān.", "Since the rain won't quit, we might as well hike another day."),
                ("修不好了，索性换一台新的。", "Xiūbùhǎo le, suǒxìng huàn yì tái xīn de.", "It can't be fixed—let's just replace it with a new one."),
            ],
        ),
        gspec(
            "Blunt Decisiveness: 干脆…",
            "Situation, S + 干脆 + Direct Option",
            "Colloquial-to-semi-formal adverb highlighting a crisp, no-nonsense choice without half measures.",
            ("干脆", "索性"),
            [
                ("电话说不清，干脆见面谈吧。", "Diànhuà shuōbùqīng, gāncuì jiànmiàn tán ba.", "It's unclear over the phone—let's just meet in person."),
                ("他干脆辞掉旧工作去创业了。", "Tā gāncuì cídiào jiù gōngzuò qù chuàngyè le.", "He simply quit his old job to start a business."),
            ],
        ),
        gspec(
            "Reinforcing Reason: 况且…",
            "Reason A，况且 + Additional Stronger Reason B",
            "Adds a decisive extra argument strengthening a prior refusal, recommendation, or claim.",
            ("况且", "而且"),
            [
                ("我今天很累，况且明天还要早起。", "Wǒ jīntiān hěn lèi, kuàngqiě míngtiān hái yào zǎoqǐ.", "I'm tired today—besides, I have to get up early tomorrow."),
                ("预算不足，况且技术尚未成熟。", "Yùsuàn bùzú, kuàngqiě jìshù shàngwèi chéngshú.", "The budget is tight; moreover, the tech isn't mature yet."),
            ],
        ),
        gspec(
            "Resolute Concession: 纵然…也…",
            "纵然 + Extreme Obstacle, S + 也 + Unyielding Clause",
            "Literary and elevated equivalent of 即使…也…, conveying heroic or solemn resolve.",
            ("纵然", "即便"),
            [
                ("纵然前路坎坷，我们亦不轻言放弃。", "Zòngrán qiánlù kǎnkě, wǒmen yì bù qīngyán fàngqì.", "Even if the road ahead is rugged, we won't easily give up."),
                ("纵然一时受挫，信念依然坚定。", "Zòngrán yìshí shòucuò, xìnniàn yīrán jiāndìng.", "Even when temporarily set back, conviction remains firm."),
            ],
        ),
        gspec(
            "Formal Hypothetical: 即便…也…",
            "即便 + Hypothetical Condition, S + 也 / 仍 + VP",
            " Crisp formal alternative to 即使, ubiquitous in news editorials and policy papers.",
            ("即便",),
            [
                ("即便成本上升，服务标准也不能降低。", "Jíbiàn chéngběn shàngshēng, fúwù biāozhǔn yě bùnéng jiàngdī.", "Even if costs rise, service standards must not drop."),
                ("即便天气寒冷，现场依旧座无虚席。", "Jíbiàn tiānqì hánlěng, xiànchǎng yījiù zuòwúxūxí.", "Even in freezing weather, every seat was filled."),
            ],
        ),
        gspec(
            "Precision Reframing: 与其说…不如说…",
            "与其说 + Label A, 不如说 + More Accurate Label B",
            "Refines a characterization from a loose description to a sharper, truer interpretation.",
            ("与其说", "不如说"),
            [
                ("与其说他严肃，不如说他严谨。", "Yǔqí shuō tā yánsù, bùrú shuō tā yánjǐn.", "Rather than calling him stern, it's fairer to say he's rigorous."),
                ("与其说是运气，不如说是长期积累。", "Yǔqí shuō shì yùnqi, bùrú shuō shì chángqī jīlěi.", "It's less luck than long-term accumulation."),
            ],
        ),
        gspec(
            "Double Negation Parallel: 既非…亦非…",
            "S + 既非 + A, 亦非 + B",
            "Crisp literary parallel rejecting two mistaken labels at once before clarifying what something really is.",
            ("亦", "既非"),
            [
                ("这一现象既非偶然，亦非短期波动。", "Zhè yí xiànxiàng jìfēi ǒurán, yìfēi duǎnqī bōdòng.", "This phenomenon is neither accidental nor a short-term blip."),
                ("成功的秘诀既非天赋，亦非侥幸。", "Chénggōng de mìjué jìfēi tiānfù, yìfēi jiǎoxìng.", "Success is neither mere talent nor fluke."),
            ],
        ),
        gspec(
            "Absolute Imperative: 非…不可",
            "S + 非 + Action / Item + 不可",
            "Expresses unshakable necessity or stubborn insistence ('must absolutely...').",
            ("非", "不可"),
            [
                ("这件事他非亲自去办不可。", "Zhè jiàn shì tā fēi qīnzì qù bàn bùkě.", "He insists on handling this matter personally."),
                ("要学好语法，非多读多写不可。", "Yào xuéhǎo yǔfǎ, fēi duō dú duō xiě bùkě.", "To master grammar, you simply must read and write extensively."),
            ],
        ),
        gspec(
            "Exhaustive Scope: 不外乎…",
            "Cause / Answer + 不外乎 + Finite List",
            "States that all possibilities fall within a neat, bounded set ('boils down to nothing outside...').",
            ("不外乎",),
            [
                ("失败的原因不外乎骄傲与懈怠。", "Shībài de yuányīn búwàihū jiāo'ào yǔ xièdài.", "The causes of failure boil down to pride and complacency."),
                ("各方关切不外乎价格与售后。", "Gèfāng guānqiè búwàihū jiàgé yǔ shòuhòu.", "Everyone's concerns come down to price and after-sales service."),
            ],
        ),
        gspec(
            "Inevitable Friction: 免不了…",
            "Process, S + 免不了 + VP",
            "Acknowledges that minor friction, cost, or mistakes are virtually unavoidable in a real undertaking.",
            ("免不了",),
            [
                ("改革初期免不了遇到阻力。", "Gǎigé chūqī miǎnbùliǎo yùdào zǔlì.", "Early reform inevitably runs into resistance."),
                ("长途旅行免不了有些疲惫。", "Chángtú lǚxíng miǎnbùliǎo yǒuxiē píbèi.", "Long travel can't help bringing some fatigue."),
            ],
        ),
        gspec(
            "Strong Projection: 势必…",
            "Cause / Trend + 势必 + Strong Outcome",
            "Forecasts an almost certain downstream consequence from current momentum.",
            ("势必", "必然"),
            [
                ("若忽视研发，竞争力势必下滑。", "Ruò hūshì yánfā, jìngzhēnglì shìbì xiàhuá.", "Neglecting R&D is bound to erode competitiveness."),
                ("此举势必对行业格局产生深远影响。", "Cǐ jǔ shìbì duì hángyè géjú chǎnshēng shēnyuǎn yǐngxiǎng.", "This move is sure to reshape the industry landscape."),
            ],
        ),
        gspec(
            "Guarded Possibility: 未必不…",
            "S + 未必不 + VP / Adj",
            "Subtle litotes ('might very well...') used to soften bold predictions or keep doors open.",
            ("未必",),
            [
                ("换个角度思考，未必不是好事。", "Huàn gè jiǎodù sīkǎo, wèibì bú shì hǎoshì.", "Looked at differently, it may well be a blessing."),
                ("他虽然犹豫，未必不愿合作。", "Tā suīrán yóuyù, wèibì bú yuàn hézuò.", "Though hesitant, he isn't necessarily unwilling to cooperate."),
            ],
        ),
        gspec(
            "Parity Comparison: 不亚于…",
            "A + (的重要性 / 难度) + 不亚于 + B",
            "Compares two items formally to show A is every bit as significant or demanding as B.",
            ("不亚于", "亚于"),
            [
                ("听力的难度不亚于阅读理解。", "Tīnglì de nándù bú yàyú yuèdú lǐjiě.", "Listening is no less challenging than reading comprehension."),
                ("团队文化的重要性不亚于战略规划。", "Tuánduì wénhuà de zhòngyàoxìng bú yàyú zhànlüè guīhuà.", "Team culture matters no less than strategic planning."),
            ],
        ),
        gspec(
            "Escalating Range: 乃至…",
            "A, B, 乃至 + Broader / Higher C",
            "Extends a scope gracefully upward to the widest or most consequential level ('and even up to').",
            ("乃至",),
            [
                ("这项技术惠及城市、乡村乃至偏远地区。", "Zhè xiàng jìshù huìjí chéngshì, xiāngcūn nǎizhì piānyuǎn dìqū.", "This technology benefits cities, villages, and even remote regions."),
                ("他的影响波及学界乃至整个社会。", "Tā de yǐngxiǎng bōjí xuéjiè nǎizhì zhěnggè shèhuì.", "His influence reached academia and even society at large."),
            ],
        ),
        gspec(
            "Leveraging an Occasion: 借此…",
            "Event, S + 借此 + Purposeful Action",
            "Uses an ongoing event or moment as a convenient springboard for a statement or gesture.",
            ("借此", "借"),
            [
                ("我谨借此机会向各位表示诚挚谢意。", "Wǒ jǐn jiècǐ jīhuì xiàng gèwèi biǎoshì chéngzhì xièyì.", "I take this opportunity to express sincere gratitude to all."),
                ("球队借此热身赛检验了新战术。", "Qiúduì jiècǐ rèshēnsài jiǎnyàn le xīn zhànshù.", "The team used this warm-up match to test new tactics."),
            ],
        ),
        gspec(
            "Evidential Action: 据此…",
            "Finding / Rule。据此，Action / Ruling",
            "Legal and analytical linker meaning 'in accordance with this / on this basis'.",
            ("据此", "依据"),
            [
                ("委员会据此修订了评审细则。", "Wěiyuánhuì jùcǐ xiūdìng le píngshěn xìzé.", "On this basis, the committee revised the review guidelines."),
                ("双方据此达成了初步共识。", "Shuāngfāng jùcǐ dáchéng le chūbù gòngshí.", "Based on this, both sides reached initial consensus."),
            ],
        ),
        gspec(
            "Back-Referring Premise: 鉴于此…",
            "Prior Analysis。鉴于此，Recommendation",
            "Pairs cleanly with multi-sentence analysis to launch a measured action plan.",
            ("鉴于", "因此"),
            [
                ("鉴于此，我们建议分阶段推进试点。", "Jiànyú cǐ, wǒmen jiànyì fēn jiēduàn tuījìn shìdiǎn.", "Given this, we suggest rolling out the pilot in phases."),
                ("鉴于此，提前沟通尤为关键。", "Jiànyú cǐ, tíqián gōutōng yóuwéi guānjiàn.", "In light of this, early communication is especially vital."),
            ],
        ),
        gspec(
            "Academic Synthesis: 综上所述",
            "综上所述，Thesis Restated",
            "Gold-standard closing transition for formal essays, reports, and HSK 6 writing prompts.",
            ("综上", "总结"),
            [
                ("综上所述，均衡发展方能行稳致远。", "Zōngshàngsuǒshù, jūnhéng fāzhǎn fāng néng xíngwěnzhìyuǎn.", "In summary, balanced growth alone sustains long-term progress."),
                ("综上所述，该方案兼具可行性与经济性。", "Zōngshàngsuǒshù, gāi fāng'àn jiānjù kěxíngxìng yǔ jīngjìxìng.", "To sum up, the plan is both feasible and economical."),
            ],
        ),
        gspec(
            "Distilling in One Line: 一言以蔽之",
            "一言以蔽之，Core Verdict",
            "Elegant idiom-frame meaning 'to sum it up in a single phrase', condensing complex commentary.",
            ("一言以蔽之", "概括"),
            [
                ("一言以蔽之，细节决定成败。", "Yìyányǐbìzhī, xìjié juédìng chéngbài.", "In a word, details determine success or failure."),
                ("一言以蔽之，唯有实干才能破局。", "Yìyányǐbìzhī, wéiyǒu shígàn cái néng pòjú.", "To put it briefly, only practical action breaks the deadlock."),
            ],
            idiom=True,
        ),
        gspec(
            "Self-Evident Framing: 显而易见",
            "显而易见，Indisputable Fact",
            "Introduces a conclusion so well supported that it should be immediately plain to the reader.",
            ("显而易见", "明显"),
            [
                ("显而易见，忽视保养会缩短设备寿命。", "Xiǎn'éryìjiàn, hūshì bǎoyǎng huì suōduǎn shèbèi shòumìng.", "Evidently, neglecting maintenance shortens equipment life."),
                ("其积极影响显而易见。", "Qí jījí yǐngxiǎng xiǎn'éryìjiàn.", "Its positive impact is plain to see."),
            ],
            idiom=True,
        ),
        gspec(
            "Mandatory Attention: 不容忽视",
            "Factor + 不容忽视",
            "High-frequency commentary predicate flagging risks or variables that must not be overlooked.",
            ("不容忽视", "忽视"),
            [
                ("网络安全风险不容忽视。", "Wǎngluò ānquán fēngxiǎn bùróng hūshì.", "Cybersecurity risks cannot be ignored."),
                ("文化差异对沟通的影响不容忽视。", "Wénhuà chāyì duì gōutōng de yǐngxiǎng bùróng hūshì.", "The impact of cultural differences on communication must not be overlooked."),
            ],
            idiom=True,
        ),
        gspec(
            "Undeniable Concession: 不可否认",
            "不可否认，Acknowledged Fact，但…",
            "Polished editorial opener conceding an objective truth before introducing nuance or challenge.",
            ("不可否认", "否认"),
            [
                ("不可否认，人工智能正重塑许多行业。", "Bùkě fǒurèn, réngōng zhìnéng zhèng chóngsù xǔduō hángyè.", "Undeniably, AI is reshaping many industries."),
                ("不可否认他付出了巨大心血。", "Bùkě fǒurèn tā fùchū le jùdà xīnxuè.", "It cannot be denied that he poured immense effort into it."),
            ],
            idiom=True,
        ),
        gspec(
            "Certainty Marker: 毋庸置疑",
            "毋庸置疑，Claim / Subject + 的地位毋庸置疑",
            "Strong formal affirmation meaning 'beyond a shadow of a doubt'.",
            ("毋庸置疑", "毫无疑问"),
            [
                ("母语阅读对写作能力的促进毋庸置疑。", "Mǔyǔ yuèdú duì xiězuò nénglì de cùjìn wúyōngzhìyí.", "The boost reading gives writing ability is beyond doubt."),
                ("毋庸置疑，诚信是立身之本。", "Wúyōngzhìyí, chéngxìn shì lìshēn zhī běn.", "Without question, integrity is foundational."),
            ],
            idiom=True,
        ),
        gspec(
            "Root-Cause Verdict: 归根结底",
            "归根结底，Fundamental Principle",
            "Higher-register twin of 归根到底, steering discussion straight to its ultimate driver.",
            ("归根结底", "根本"),
            [
                ("竞争归根结底是人才的竞争。", "Jìngzhēng guīgēnjiédǐ shì réncái de jìngzhēng.", "Competition ultimately comes down to talent."),
                ("幸福感归根结底源自内心的满足。", "Xìngfúgǎn guīgēnjiédǐ yuánzì nèixīn de mǎnzú.", "Happiness ultimately springs from inner contentment."),
            ],
            idiom=True,
        ),
        gspec(
            "Formal Passive: 由…所 + V",
            "Result + 由 + Agent + 所 + V",
            "Academic passive highlighting explicit agency and authorship without spoken 被.",
            ("由", "所"),
            [
                ("该理论由多位学者所共同创立。", "Gāi lǐlùn yóu duō wèi xuézhě suǒ gòngtóng chuànglì.", "This theory was jointly founded by several scholars."),
                ("波动主要由季节性因素所引起。", "Bōdòng zhǔyào yóu jìjiéxìng yīnsù suǒ yǐnqǐ.", "The fluctuation is mainly triggered by seasonal factors."),
            ],
        ),
        gspec(
            "Separable Verbs & Insertion",
            "V + Asp / Time / Measure + O (e.g. 见了一面)",
            "Advanced learners avoid *见面了她; instead insert duration, aspect, or possessives inside separable verb-object compounds.",
            ("见面", "帮忙", "散步"),
            [
                ("我们去年在上海见过一次面。", "Wǒmen qùnián zài Shànghǎi jiànguo yí cì miàn.", "We met once in Shanghai last year."),
                ("这次多亏他帮了我一个大忙。", "Zhè cì duōkuī tā bāng le wǒ yígè dà máng.", "Thanks to him for doing me a huge favor this time."),
            ],
        ),
        gspec(
            "Formal Disyllabic Verb-Object Collocation",
            "加以 / 予以 / 给予 + Abstract Object (关注 / 支持 / 评价)",
            "HSK 6 distinguishes fixed formal light-verb pairings that cannot be swapped freely like casual 给 or 做.",
            ("予以", "给予", "评价"),
            [
                ("评审专家对这项研究给予了高度评价。", "Píngshěn zhuānjiā duì zhè xiàng yánjiū jǐyǔ le gāodù píngjià.", "Reviewers gave this research high praise."),
                ("对于违规行为，有关部门将予以处罚。", "Duìyú wéiguī xíngwéi, yǒuguān bùmén jiāng yǔyǐ chǔfá.", "Relevant authorities will impose penalties on violations."),
            ],
        ),
        gspec(
            "Four-Character Idiom Syntactic Roles",
            "Idiom as Predicate / Adverbial (地) / Attributive (的)",
            "Check each idiom's grammatical slot: some take objects, some function solely as adverbs or predicates, and others carry fixed polarity.",
            ("成语", "一举", "循序"),
            [
                ("学习汉字需要循序渐进，切忌急躁。", "Xuéxí Hànzì xūyào xúnxùjiànjìn, qièjì jízào.", "Learning Hanzi requires step-by-step progress without haste."),
                ("他提出了一个一举两得的好办法。", "Tā tíchū le yígè yìjǔliǎngdé de hǎo bànfǎ.", "He proposed a clever idea that kills two birds with one stone."),
            ],
            idiom=True,
        ),
    ],
    7: [
        gspec(
            "Classical Preposition: 之于…",
            "A + 之于 + B，犹如 / 正如…",
            "Classical-tinged connective expressing essential relationship ('A in relation to B'), prized in literary and scholarly prose.",
            ("之于",),
            [
                ("词汇之于阅读，犹如砖瓦之于大厦。", "Cíhuì zhīyú yuèdú, yóurú zhuānwǎ zhīyú dàshà.", "Vocabulary is to reading what bricks are to a skyscraper."),
                ("制度之于组织，乃长久运行之基石。", "Zhìdù zhīyú zǔzhī, nǎi chángjiǔ yùnxíng zhī jīshí.", "Institutions are to organizations the cornerstone of endurance."),
            ],
        ),
        gspec(
            "Enablement Register: 得以…",
            "Favorable Condition，S + 得以 + V",
            "Formal substitute for 能够/可以 showing that an outcome became possible specifically thanks to an enabling circumstance.",
            ("得以",),
            [
                ("得益于各方协作，古籍得以完整保存。", "Déyìyú gèfāng xiézuò, gǔjí déyǐ wánzhěng bǎocún.", "Thanks to broad collaboration, the ancient texts were preserved intact."),
                ("争议经多轮协商后得以妥善化解。", "Zhēngyì jīng duō lún xiéshāng hòu déyǐ tuǒshàn huàjiě.", "After multiple rounds of talks, the dispute was amicably resolved."),
            ],
        ),
        gspec(
            "Policy Pivot: 有鉴于此…",
            "Prior Finding。有鉴于此，S + VP",
            "Even more elevated than 鉴于此, linking systemic diagnosis directly to institutional action.",
            ("有鉴于此", "鉴于"),
            [
                ("有鉴于此，学界呼吁建立统一评估标准。", "Yǒujiànyúcǐ, xuéjiè hūyù jiànlì tǒngyī pínggū biāozhǔn.", "In view of this, scholars call for unified evaluation standards."),
                ("有鉴于此，有必要重新审视现有框架。", "Yǒujiànyúcǐ, yǒu bìyào chóngxīn shěnshì xiànyǒu kuàngjià.", "Accordingly, it is necessary to re-examine the current framework."),
            ],
        ),
        gspec(
            "Exemplification Frame: 诸如…之类",
            "诸如 + Item A、Item B + 之类 (的 + N)",
            "Introduces illustrative examples smoothly in academic prose without resorting to casual 比如.",
            ("诸如", "之类"),
            [
                ("诸如气候变化之类的全球议题亟待协作。", "Zhūrú qìhòu biànhuà zhīlèi de quánqiú yìtí jídài xiézuò.", "Global issues such as climate change urgently need cooperation."),
                ("诸如偏旁部首之类的线索能显著加速识字。", "Zhūrú piānpáng bùshǒu zhīlèi de xiànsuǒ néng xiǎnzhù jiāsù shízì.", "Clues like radicals and components markedly accelerate literacy."),
            ],
        ),
        gspec(
            "Authoritative Citation: 诚如…所言",
            "诚如 + Authority + 所言，Claim",
            "Gracefully quotes a thinker, proverb, or predecessor to anchor an argument with historical weight.",
            ("诚如", "所言"),
            [
                ("诚如古人所言，千里之行始于足下。", "Chéngrú gǔrén suǒyán, qiānlǐzhīxíng shǐyú zúxià.", "As the ancients said, a thousand-mile journey begins with one step."),
                ("诚如报告所言，转型期最忌急功近利。", "Chéngrú bàogào suǒyán, zhuǎnxíngqī zuì jì jígōngjìnlì.", "As the report notes, transitions must guard against short-termism."),
            ],
        ),
        gspec(
            "Parallel Phenomenon: 无独有偶",
            "Case A。无独有偶，Case B",
            "Links two strikingly similar occurrences across different regions, fields, or eras.",
            ("无独有偶",),
            [
                ("无独有偶，另一所高校也推出了类似项目。", "Wúdúyǒu'ǒu, lìng yì suǒ gāoxiào yě tuīchū le lèisì xiàngmù.", "Coincidentally, another university launched a similar program."),
                ("无独有偶，上世纪亦曾出现相似周期。", "Wúdúyǒu'ǒu, shàng shìjì yì céng chūxiàn xiāngsì zhōuqī.", "Similarly, a parallel cycle appeared in the last century."),
            ],
            idiom=True,
        ),
        gspec(
            "Frank Admission: 毋庸讳言",
            "毋庸讳言，Uncomfortable Truth",
            "Signals intellectual honesty when acknowledging a sensitive shortcoming or obstacle openly.",
            ("毋庸讳言",),
            [
                ("毋庸讳言，地区间资源分布仍存在失衡。", "Wúyōnghuìyán, dìqū jiān zīyuán fēnbù réng cúnzài shīhéng.", "Needless to say, regional resource imbalances still persist."),
                ("毋庸讳言，早期版本尚有诸多粗糙之处。", "Wúyōnghuìyán, zǎoqī bǎnběn shàng yǒu zhūduō cūcāo zhīchù.", "Candidly, early versions still had many rough edges."),
            ],
            idiom=True,
        ),
        gspec(
            "Escalating Continuation: 不仅如此",
            "Clause A。不仅如此，Clause B",
            "Crisp cross-sentence escalator shifting discourse from one achievement or risk to an even larger one.",
            ("不仅如此", "不仅"),
            [
                ("新方案降低了能耗；不仅如此，维护也更简便。", "Xīn fāng'àn jiàngdī le nénghào; bùjǐn rúcǐ, wéihù yě gèng jiǎnbiàn.", "The new design cuts energy use; furthermore, upkeep is simpler."),
                ("不仅如此，这一趋势还延伸到了二线城市。", "Bùjǐn rúcǐ, zhè yì qūshì hái yánshēn dào le èrxiàn chéngshì.", "Beyond that, the trend also extended to second-tier cities."),
            ],
        ),
        gspec(
            "Analytical Pivot: 反观…",
            "Group A + Performance；反观 + Group B，Contrast",
            "Turns the lens abruptly to a contrasting counterpart for sharp comparative commentary.",
            ("反观",),
            [
                ("领先者持续投入创新；反观滞后者则愈发被动。", "Lǐngxiānzhě chíxù tóurù chuàngxīn; fǎnguān zhìhòuzhě zé yùfā bèidòng.", "Leaders keep investing in innovation; by contrast, laggards grow reactive."),
                ("反观过去十年，变化速度令人惊叹。", "Fǎnguān guòqù shí nián, biànhuà sùdù lìng rén jīngtàn.", "Looking back over the past decade, the pace of change is astonishing."),
            ],
        ),
        gspec(
            "Panoramic Sweep: 纵观…",
            "纵观 + Historical Span / Domain，Trend",
            "Opens essays with a sweeping bird's-eye survey across history, geography, or an entire industry.",
            ("纵观",),
            [
                ("纵观历史，开放交流往往催生繁荣。", "Zòngguān lìshǐ, kāifàng jiāoliú wǎngwǎng cuīshēng fánróng.", "Across history, open exchange has consistently spurred prosperity."),
                ("纵观全球市场，绿色转型已成共识。", "Zòngguān quánqiú shìchǎng, lǜsè zhuǎnxíng yǐ chéng gòngshí.", "Looking across global markets, green transition is now consensus."),
            ],
        ),
        gspec(
            "Formal Paraphrase: 换言之",
            "Claim A；换言之，Tighter Claim B",
            "Succinct academic twin of 换句话说, stripping wordiness from complex definitions.",
            ("换言之",),
            [
                ("效率源于取舍；换言之，有所不为方能有所为。", "Xiàolǜ yuányú qǔshě; huànyánzhī, yǒusuǒ bùwéi fāng néng yǒusuǒ wéi.", "Efficiency stems from trade-offs; in other words, saying no enables focus."),
                ("换言之，指标本身并非终极目的。", "Huànyánzhī, zhǐbiāo běnshēn bìngfēi zhōngjí mùdì.", "Put differently, the metric itself is not the ultimate goal."),
            ],
        ),
        gspec(
            "Cutting to Essence: 质言之",
            "质言之，Unvarnished Essence",
            "Ultra-concise editorial linker meaning 'to state the bare essence plainly'.",
            ("质言之",),
            [
                ("质言之，信任一旦受损，修复成本极高。", "Zhìyánzhī, xìnrèn yídàn shòusǔn, xiūfù chéngběn jí gāo.", "Plainly put, once trust breaks, rebuilding it is costly."),
                ("质言之，创新离不开容错土壤。", "Zhìyánzhī, chuàngxīn líbùkāi róngcuò tǔrǎng.", "Fundamentally, innovation needs room for error."),
            ],
        ),
        gspec(
            "Terse Summary: 简言之 / 概言之",
            "简言之，Core Takeaway",
            "High-precision rhetorical signposts that condense multi-layered reasoning into one memorable sentence.",
            ("简言之", "概言之"),
            [
                ("简言之，重质不重量才是长久之道。", "Jiǎnyánzhī, zhòng zhì bú zhòng liàng cái shì chángjiǔ zhī dào.", "In brief, quality over quantity is the lasting path."),
                ("概言之，该时期呈现出多元化特征。", "Gàiyánzhī, gāi shíqī chéngxiàn chū duōyuánhuà tèzhēng.", "Broadly speaking, that era displayed pluralistic traits."),
            ],
        ),
        gspec(
            "Formal Counter-Turn: 诚然…然而…",
            "诚然 + Clause A，然而 + Deeper Counter-Clause B",
            "Elevated dialectical pairing suited to position papers and critical essays.",
            ("诚然", "然而"),
            [
                ("诚然短期波动难免，然而长期趋势向好。", "Chéngrán duǎnqī bōdòng nánmiǎn, rán'ér chángqī qūshì xiànghǎo.", "Granted short-term swings occur, yet the long-term trend is positive."),
                ("诚然规则繁复，然而正是秩序之保障。", "Chéngrán guīzé fánfù, rán'ér zhèng shì zhìxù zhī bǎozhàng.", "True, rules are intricate; nevertheless, they safeguard order."),
            ],
        ),
        gspec(
            "Noble Preference: 与其…毋宁…",
            "与其 + Lesser Path，毋宁 + Principled Path",
            "Literary elevated variant of 与其…不如…, carrying philosophical or moral gravity.",
            ("毋宁", "与其"),
            [
                ("与其随波逐流，毋宁坚守独立判断。", "Yǔqí suíbōzhúliú, wúníng jiānshǒu dúlì pànduàn.", "Rather than drifting with the crowd, better to uphold independent judgment."),
                ("与其仓促定论，毋宁审慎求证。", "Yǔqí cāngcù dìnglùn, wúníng shěnshèn qiúzhèng.", "Better to verify carefully than rush to a verdict."),
            ],
        ),
        gspec(
            "Terse Concession: 虽…然…",
            "虽 + Clause A，然 + Clause B",
            "Compact semi-classical cadence giving prose brisk rhythm without losing clarity.",
            ("虽", "然"),
            [
                ("此举虽耗时较长，然效果颇为显著。", "Cǐ jǔ suī hàoshí jiào cháng, rán xiàoguǒ pōwéi xiǎnzhù.", "Though time-consuming, this measure yielded remarkable results."),
                ("虽处逆境，然其志不改。", "Suī chǔ nìjìng, rán qí zhì bù gǎi.", "Though facing adversity, his resolve never wavered."),
            ],
        ),
        gspec(
            "Formal Pairing: 既…且…",
            "S + 既 + A + 且 + B",
            "Tight classical-flavored twin of 既…又…, preferred in concise four-to-eight syllable phrases.",
            ("既", "且"),
            [
                ("此论据既翔实且严密。", "Cǐ lùnjù jì xiángshí qiě yánmì.", "This argument is both well-documented and rigorous."),
                ("其文风既凝练且富有感染力。", "Qí wénfēng jì níngliàn qiě fùyǒu gǎnrǎnlì.", "The style is both concise and evocative."),
            ],
        ),
        gspec(
            "Literary Escalation: 非惟…抑且…",
            "非惟 + A，抑且 + B",
            "Classical progressive pattern equivalent to 不仅…而且…, lending elevated rhetorical cadence.",
            ("非惟", "抑且"),
            [
                ("阅读非惟增广见闻，抑且陶冶性情。", "Yuèdú fēiwéi zēngguǎng jiànwén, yìqiě táoyě xìngqíng.", "Reading not only broadens horizons but also cultivates character."),
                ("非惟一时之利，抑且百世之基。", "Fēiwéi yìshí zhī lì, yìqiě bǎishì zhī jī.", "Not merely a passing gain, but a foundation for generations."),
            ],
        ),
        gspec(
            "Root Explanation: 盖因…",
            "Outcome，盖因 + Underlying Reason",
            "Refined literary-commentary marker attributing an outcome to its probable deeper cause.",
            ("盖因",),
            [
                ("此风潮之所以兴起，盖因消费观念迭代。", "Cǐ fēngcháo zhīsuǒyǐ xīngqǐ, gàiyīn xiāofèi guānniàn diédài.", "This trend arose largely because consumer mindsets evolved."),
                ("其屡试不爽，盖因紧扣人性弱点。", "Qí lǚshìbùshuǎng, gàiyīn jǐnkòu rénxìng ruòdiǎn.", "It works repeatedly precisely because it taps human bias."),
            ],
        ),
        gspec(
            "Speculative Option: 抑或是…",
            "Hypothesis A，抑或是 + Hypothesis B",
            "Explores competing scholarly interpretations neutrally without forcing premature certainty.",
            ("抑或",),
            [
                ("此现象源自结构性变迁，抑或是周期回摆？", "Cǐ xiànxiàng yuánzì jiégòuxìng biànqiān, yìhuò shì zhōuqī huíbǎi?", "Does this reflect structural shift, or merely a cyclical swing?"),
                ("抑或是出于审慎考量，当局暂缓推行。", "Yìhuò shì chūyú shěnshèn kǎoliáng, dāngjú zànhuǎn tuīxíng.", "Or perhaps out of caution, authorities paused rollout."),
            ],
        ),
        gspec(
            "High Praise Frame: 诚可谓…",
            "Subject + 诚可谓 + Elevated Judgment",
            "Rhetorical stamp of endorsement meaning 'truly may be called...', common in literary reviews.",
            ("可谓",),
            [
                ("耗时十载编撰而成，诚可谓匠心独运。", "Hàoshí shí zǎi biānzhuàn érchéng, chéng kěwèi jiàngxīndúyùn.", "Compiled over ten years, it truly shows remarkable craftsmanship."),
                ("此番破冰之举，诚可谓里程碑事件。", "Cǐ fān pòbīng zhī jǔ, chéng kěwèi lǐchéngbēi shìjiàn.", "This ice-breaking step truly constitutes a milestone."),
            ],
        ),
        gspec(
            "Elevated Intensifier: 殊为…",
            "S + 殊为 + Adj (不易 / 罕见 / 可贵)",
            "Dignified adverb meaning 'exceedingly / remarkably', raising tone well above casual 非常.",
            ("殊为",),
            [
                ("能在纷扰中保持清醒，殊为难得。", "Néng zài fēnrǎo zhōng bǎochí qīngxǐng, shūwéi nándé.", "Staying clear-headed amid turmoil is remarkably rare."),
                ("此类跨学科合作在过往殊为罕见。", "Cǐ lèi kuàxuékē hézuò zài guòwǎng shūwéi hǎnjiàn.", "Such cross-disciplinary collaboration was exceedingly rare in the past."),
            ],
        ),
        gspec(
            "Possessing Quality: 颇具…",
            "S + 颇具 + Abstract Noun (启发 / 争议 / 特色)",
            "Polished verb-object frame meaning 'quite rich in / considerably possessing', ideal for critiques.",
            ("颇具",),
            [
                ("他的观点颇具前瞻性。", "Tā de guāndiǎn pōjù qiánzhānxìng.", "His viewpoint is notably forward-looking."),
                ("这座古镇的建筑风格颇具地方特色。", "Zhè zuò gǔzhèn de jiànzhù fēnggé pōjù dìfāng tèsè.", "The ancient town's architecture has strong local character."),
            ],
        ),
        gspec(
            "Urgent Need: 亟待…",
            "Issue + 亟待 + V (解决 / 完善 / 规范)",
            "High-urgency written verb meaning 'urgently awaits / cries out to be', stronger than 急需.",
            ("亟待",),
            [
                ("行业标准尚存空白，亟待完善。", "Hángyè biāozhǔn shàng cún kòngbái, jídài wánshàn.", "Industry standards still have gaps that urgently need filling."),
                ("老旧管网改造亟待提上日程。", "Lǎojiù guǎnwǎng gǎizào jídài tíshàng rìchéng.", "Upgrading aging pipelines urgently needs scheduling."),
            ],
        ),
        gspec(
            "Stated Objective: 旨在…",
            "Initiative / Policy + 旨在 + VP",
            "Crisp formal marker specifying institutional intent ('is aimed at...').",
            ("旨在",),
            [
                ("本次修订旨在提升数据透明度。", "Běn cì xiūdìng zhǐzài tíshēng shùjù tòumíngdù.", "This revision aims to improve data transparency."),
                ("专项基金旨在扶持青年科研人才。", "Zhuānxiàng jījīn zhǐzài fúchí qīngnián kēyán réncái.", "The dedicated fund aims to support young researchers."),
            ],
        ),
        gspec(
            "Classical Passive: 为…所…",
            "Patient + 为 + Agent + 所 + V",
            "Literary passive imparting gravitas and conciseness to formal narrative and scholarly analysis.",
            ("为", "所"),
            [
                ("其独特视角为后世学者所广泛引用。", "Qí dútè shìjiǎo wéi hòushì xuézhě suǒ guǎngfàn yǐnyòng.", "His distinctive view was widely cited by later scholars."),
                ("切莫为表象所迷惑。", "Qièmò wéi biǎoxiàng suǒ míhuò.", "Never be deceived by surface appearances."),
            ],
        ),
        gspec(
            "Catalyst Framing: 以…为契机",
            "以 + Milestone / Event + 为契机，VP",
            "Frames an event as a strategic turning point launching broader transformation.",
            ("契机",),
            [
                ("企业以数字化转型为契机重塑供应链。", "Qǐyè yǐ shùzìhuà zhuǎnxíng wéi qìjī chóngsù gōngyìngliàn.", "Firms leveraged digital transformation to reshape supply chains."),
                ("以本次论坛为契机深化国际合作。", "Yǐ běn cì lùntán wéi qìjī shēnhuà guójì hézuò.", "Use this forum as a springboard to deepen international ties."),
            ],
        ),
        gspec(
            "Platform Anchor: 以…为依托",
            "以 + Resource / Platform + 为依托，VP",
            "Indicates building an initiative atop a reliable institutional, geographic, or technical backbone.",
            ("依托",),
            [
                ("该平台以海量语料为依托训练离线模型。", "Gāi píngtái yǐ hǎiliàng yǔliào wéi yītuō xùnliàn líxiàn móxíng.", "The platform relies on vast corpora to train offline models."),
                ("新区以交通枢纽为依托集聚产业。", "Xīnqū yǐ jiāotōng shūniǔ wéi yītuō jíjù chǎnyè.", "The new district clusters industry around its transit hub."),
            ],
        ),
        gspec(
            "Discourse Context: 在…语境下",
            "在 + Domain / Cultural + 语境下，Interpretation",
            "Qualifies meaning, policy, or theory within a defined historical, cultural, or pragmatic context.",
            ("语境",),
            [
                ("同一个词在不同语境下含义迥异。", "Tóng yígè cí zài bùtóng yǔjìng xià hányì jiǒngyì.", "The same word shifts sharply in meaning across contexts."),
                ("在全球化语境下，跨文化素养尤为关键。", "Zài quánqiúhuà yǔjìng xià, kuàwénhuà sùyǎng yóuwéi guānjiàn.", "Within globalization, cross-cultural literacy is crucial."),
            ],
        ),
        gspec(
            "Scoped Commentary: 就…而言",
            "就 + Specific Dimension + 而言，Judgment",
            "Precision limiter isolating one evaluation dimension without overgeneralizing.",
            ("就", "而言"),
            [
                ("就性价比而言，此型号极具竞争力。", "Jiù xìngjiàbǐ éryán, cǐ xínghào jíjù jìngzhēnglì.", "In terms of value for money, this model is highly competitive."),
                ("就文笔而言，这几篇散文尤为出色。", "Jiù wénbǐ éryán, zhè jǐ piān sǎnwén yóuwéi chūsè.", "As prose goes, these essays stand out especially."),
            ],
        ),
        gspec(
            "Grounded Posture: 立足于…",
            "立足于 + Reality / Advantage，Strategy",
            "Signals staying firmly anchored in reality or core strength rather than abstract wishful thinking.",
            ("立足",),
            [
                ("产品设计须立足于真实用户场景。", "Chǎnpǐn shèjì xū lìzú yú zhēnshí yònghù chǎngjǐng.", "Product design must stay grounded in real user workflows."),
                ("立足于本土文化，方可讲好时代故事。", "Lìzú yú běntǔ wénhuà, fāng kě jiǎnghǎo shídài gùshi.", "Anchored in local culture, contemporary stories resonate best."),
            ],
        ),
        gspec(
            "Strategic Horizon: 着眼于…",
            "着眼于 + Long-Term Goal / Big Picture",
            "Pairs well with 立足于 to contrast present footing with future-facing vision.",
            ("着眼",),
            [
                ("既要解决眼前痛点，更要着眼于长远布局。", "Jì yào jiějué yǎnqián tòngdiǎn, gèng yào zhuóyǎn yú chángyuǎn bùjú.", "Solve immediate pain points while keeping an eye on long-term positioning."),
                ("教育改革应着眼于培养独立思考能力。", "Jiàoyù gǎigé yīng zhuóyǎn yú péiyǎng dúlì sīkǎo nénglì.", "Education reform should focus on cultivating independent thinking."),
            ],
        ),
        gspec(
            "Sustained Dedication: 致力于…",
            "Organization / Person + 致力于 + Mission",
            "States long-term, purposeful dedication to a lofty mission or sustained research line.",
            ("致力于", "致力"),
            [
                ("该实验室长期致力于低功耗芯片研究。", "Gāi shíyànshì chángqī zhìlìyú dīgōnghào xīnpiàn yánjiū.", "The lab is dedicated to low-power chip research."),
                ("她毕生致力于乡村儿童阅读推广。", "Tā bìshēng zhìlìyú xiāngcūn értóng yuèdú tuīguǎn.", "She devoted her life to promoting rural children's reading."),
            ],
        ),
        gspec(
            "Observed Tendency: 倾向于…",
            "S + (更) 倾向于 + VP / Interpretation",
            "Measured analytical phrasing capturing statistical preference or interpretive lean without overstating.",
            ("倾向",),
            [
                ("年轻受众更倾向于通过短视频获取资讯。", "Niánqīng shòuzhòng gèng qīngxiàngyú tōngguò duǎnshìpín huòqǔ zīxùn.", "Younger audiences tend to get news via short videos."),
                ("专家们倾向于保留原有的核心架构。", "Zhuānjiāmen qīngxiàngyú bǎoliú yuányǒu de héxīn jiàgòu.", "Experts lean toward retaining the original core architecture."),
            ],
        ),
        gspec(
            "Credit & Benefit: 得益于…",
            "Achievement + 得益于 + Contributing Factor",
            "Formal positive-cause counterpart of 由于, crediting favorable factors behind success.",
            ("得益",),
            [
                ("进度超前得益于前期周密筹划。", "Jìndù chāoqián déyìyú qiánqī zhōumì chóuhuà.", "Being ahead of schedule owes to careful early planning."),
                ("效率跃升得益于自动化工具的引入。", "Xiàolǜ yuèshēng déyìyú zìdònghuà gōngjù de yǐnrù.", "The efficiency leap stems from adopting automation tools."),
            ],
        ),
        gspec(
            "External Constraint: 受制于…",
            "S + 受制于 + Bottleneck / Constraint",
            "Pins stagnation or trade-offs squarely on an objective limiting factor.",
            ("受制",),
            [
                ("早期设备受制于电池容量，续航有限。", "Zǎoqī shèbèi shòuzhìyú diànchí róngliàng, xùháng yǒuxiàn.", "Early devices were constrained by battery capacity."),
                ("扩产计划暂时受制于原材料供应。", "Kuòchǎn jìhuà zànshí shòuzhìyú yuáncáiliào gōngyìng.", "Expansion is temporarily limited by raw-material supply."),
            ],
        ),
        gspec(
            "Contingent Variable: 取决于…",
            "Outcome + 取决于 + Deciding Factor",
            "Crisp dependency phrasing defining which variable governs an uncertain outcome.",
            ("取决",),
            [
                ("谈判成败取决于双方能否相向而行。", "Tánpàn chéngbài qǔjuéyú shuāngfāng néngfǒu xiāngxiàng'érxíng.", "Talks hinge on whether both sides can meet halfway."),
                ("记忆留存率高度取决于复习间隔。", "Jìyì liúcúnlǜ gāodù qǔjuéyú fùxí jiàngé.", "Memory retention depends heavily on review spacing."),
            ],
        ),
        gspec(
            "Analytical Attribution: 归因于…",
            "将 + Phenomenon + 归因于 + Cause",
            "Academic attribution frame distinguishing rigorous evidence from simplistic single-cause claims.",
            ("归因",),
            [
                ("研究者将这一分化归因于教育投入差异。", "Yánjiūzhě jiāng zhè yì fēnhuà guīyīnyú jiàoyù tóurù chāyì.", "Researchers attributed the divergence to differing education investment."),
                ("不宜将复杂结果简单归因于单一因素。", "Bùyí jiāng fùzá jiéguǒ jiǎndān guīyīnyú dānyī yīnsù.", "Avoid attributing complex outcomes to a single cause."),
            ],
        ),
        gspec(
            "Coordinate Idioms (并列式成语)",
            "AB + CD (symmetric synonyms or antonyms)",
            "Many four-character idioms pair two parallel two-syllable units (e.g. 丰衣足食, 深入浅出). Recognizing internal symmetry speeds reading and aids accurate collocation.",
            ("并列", "深入浅出", "丰衣足食"),
            [
                ("这位教授讲解问题总能深入浅出。", "Zhè wèi jiàoshòu jiǎngjiě wèntí zǒng néng shēnrùqiǎnchū.", "This professor always explains complex topics accessibly."),
                ("方案设计应当统筹兼顾、标本兼治。", "Fāng'àn shèjì yīngdāng tǒngchóujiāngù, biāoběnjiānzhì.", "Plans should balance priorities and tackle both symptoms and roots."),
            ],
            idiom=True,
        ),
        gspec(
            "Modifier-Head Idioms (偏正式成语)",
            "[Modifier] + [Head] (e.g. 胸有成竹 / 世外桃源)",
            "The first two characters qualify the core image in the final two; these idioms naturally serve as vivid attributive modifiers (的) or predicates.",
            ("桃源", "成竹", "如日中天"),
            [
                ("他早已胸有成竹，答辩十分流畅。", "Tā zǎoyǐ xiōngyǒuchéngzhú, dábiàn shífēn liúchàng.", "Fully prepared beforehand, he defended his thesis smoothly."),
                ("这片山谷宛如远离尘嚣的世外桃源。", "Zhè piàn shāngǔ wǎnrú yuǎnlí chénxiāo de shìwàitáoyuán.", "This valley resembles a secluded utopia far from the bustle."),
            ],
            idiom=True,
        ),
        gspec(
            "Verb-Object Idioms (动宾式成语)",
            "V + O + V + O (e.g. 尽心尽力 / 改头换面)",
            "Pairs two verb-object units for rhythmic emphasis; typically functions as predicate or adverbial manner phrase.",
            ("尽心", "一举", "雪中送炭"),
            [
                ("困境中的援手堪称雪中送炭。", "Kùnjìng zhōng de yuánshǒu kānchēng xuězhōngsòngtàn.", "Aid during hardship is truly timely relief."),
                ("他始终尽心尽力推进社区服务。", "Tā shǐzhōng jìnxīnjìnlì tuījìn shèqū fúwù.", "He consistently devoted himself wholeheartedly to community service."),
            ],
            idiom=True,
        ),
        gspec(
            "Subject-Predicate Idioms (主谓式成语)",
            "[Subject] + [Predicate] (e.g. 愚公移山 / 胸怀宽广)",
            "Contains an internal clause with its own subject and predicate, lending narrative compression to expository prose.",
            ("移山", "胸怀", "万众一心"),
            [
                ("面对艰巨工程，需发扬愚公移山的精神。", "Miànduì jiānjù gōngchéng, xū fāyáng yúgōngyíshān de jīngshén.", "Facing daunting projects calls for unyielding perseverance."),
                ("只要万众一心，难关终将攻克。", "Zhǐyào wànzhòngyìxīn, nánguān zhōngjiāng gōngkè.", "United in purpose, every hurdle will be overcome."),
            ],
            idiom=True,
        ),
        gspec(
            "Serial-Verb Idioms (连动与兼语成语)",
            "Action 1 → Action 2 (e.g. 闻鸡起舞 / 抛砖引玉)",
            "Compresses a sequence of cause-and-follow-up actions into four syllables, adding narrative dynamism.",
            ("抛砖引玉", "闻鸡起舞", "举一反三"),
            [
                ("我先抛砖引玉，欢迎大家踊跃发言。", "Wǒ xiān pāozhuānyǐnyù, huānyíng dàjiā yǒngyuè fāyán.", "I'll share a starter thought to invite everyone's insights."),
                ("高阶学习贵在融会贯通、举一反三。", "Gāojiē xuéxí guì zài rónghuìguàntōng, jǔyìfǎnsān.", "Advanced study thrives on connecting ideas and inferring across cases."),
            ],
            idiom=True,
        ),
        gspec(
            "Causal & Contrastive Idioms (因果与转折成语)",
            "Cause → Effect / Surface ↔ Reality",
            "Idioms like 水落石出 or 弄巧成拙 pack an entire causal arc inside a single predicate slot.",
            ("水落石出", "适得其反", "事半功倍"),
            [
                ("真相终会水落石出。", "Zhēnxiàng zhōng huì shuǐluòshíchū.", "The truth will eventually come to light."),
                ("方法得当则事半功倍，反之适得其反。", "Fāngfǎ dédàng zé shìbàngōngbèi, fǎnzhī shìdéqífǎn.", "With the right method effort pays double; otherwise it backfires."),
            ],
            idiom=True,
        ),
        gspec(
            "Antithesis & Parallelism (对偶修辞)",
            "Symmetric Clause A，Symmetric Clause B",
            "Balancing syntax, part of speech, and syllable count across twin clauses elevates persuasive writing and speeches.",
            ("对偶", "对称", "节奏"),
            [
                ("书山有路勤为径，学海无涯苦作舟。", "Shūshān yǒu lù qín wéi jìng, xuéhǎi wú yá kǔ zuò zhōu.", "Diligence is the path up the book-mountain; effort the boat across learning's sea."),
                ("知之者不如好之者，好之者不如乐之者。", "Zhī zhī zhě bùrú hào zhī zhě, hào zhī zhě bùrú lè zhī zhě.", "To love learning surpasses knowing it; to delight in it surpasses loving it."),
            ],
        ),
        gspec(
            "Escalation & Climax (层递修辞)",
            "Small Scope → Medium Scope → Grand Scope",
            "Arranging ideas from personal to institutional to global creates mounting rhetorical momentum.",
            ("层递", "逐层", "升级"),
            [
                ("修身、齐家、治国，层层递进。", "Xiūshēn, qíjiā, zhìguó, céngcéng dìjìn.", "Cultivate oneself, harmonize the family, govern the realm—step by step."),
                ("从个体习惯到团队规范，再到行业生态。", "Cóng gètǐ xíguàn dào tuánduì guīfàn, zài dào hángyè shēngtài.", "From personal habits to team norms, and onward to the whole ecosystem."),
            ],
        ),
        gspec(
            "Rhetorical Interrogation (反问修辞)",
            "岂能 / 何以 / 试问 + Clause？",
            "Uses formal interrogatives to state an emphatic thesis without sounding blunt or dogmatic.",
            ("试问", "何以", "岂能"),
            [
                ("若无严格质检，试问信誉何以维系？", "Ruò wú yángé zhìjiǎn, shìwèn xìnyù héyǐ wéixì?", "Without strict inspection, how could credibility survive?"),
                ("岂能因一时得失而动摇初心？", "Qǐ néng yīn yìshí déshī ér dòngyáo chūxīn?", "How could passing gains or losses shake one's original purpose?"),
            ],
        ),
        gspec(
            "Hypophora Framing (设问修辞)",
            "Self-Posed Question？+ Crisp Analytical Answer。",
            "Posing a sharp question and immediately answering it controls reader attention at key transitions.",
            ("缘何", "何谓", "究竟"),
            [
                ("何谓真正的流畅？能精准表达微妙差异也。", "Héwèi zhēnzhèng de liúchàng? Néng jīngzhǔn biǎodá wēimiào chāyì yě.", "What is true fluency? Expressing subtle nuances precisely."),
                ("此现象缘何频发？根源在于激励错配。", "Cǐ xiànxiàng yuánhé pínfā? Gēnyuán zài yú jīlì cuòpèi.", "Why does this recur? Its root lies in misaligned incentives."),
            ],
        ),
        gspec(
            "Classical Allusion Framing (典故融入)",
            "正如「…」所喻 / 恰似…",
            "Embeds historical stories or aphorisms succinctly to condense nuanced arguments into memorable imagery.",
            ("典故", "恰似", "宛如"),
            [
                ("只顾低头赶路不看方向，恰似南辕北辙。", "Zhǐ gù dītóu gǎnlù bú kàn fāngxiàng, qiàsì nányuánběizhé.", "Hurrying without checking direction is like driving north to reach south."),
                ("过早下结论犹如盲人摸象，难免片面。", "Guòzǎo xià jiélùn yóurú mángrénmōxiàng, nánmiǎn piànmiàn.", "Jumping to conclusions is like blind men feeling an elephant—bound to be partial."),
            ],
            idiom=True,
        ),
        gspec(
            "Academic Definition Frames (定义界定)",
            "所谓 + Term，是指 / 系指 + Genus + Differentia",
            "Delivers crisp scholarly definitions distinguishing a concept's broad class and defining feature.",
            ("所谓", "定义", "界定"),
            [
                ("所谓“语言迁移”，是指母语特征对二语习得的影响。", "Suǒwèi 'yǔyán qiānyí', shì zhǐ mǔyǔ tèzhēng duì èryǔ xídé de yǐngxiǎng.", "'Language transfer' refers to the effect of native-language traits on L2 acquisition."),
                ("本文将其界定为可持续的长期竞争力。", "Běnwén jiāng qí jièdìng wéi kěchíxù de chángqī jìngzhēnglì.", "This paper defines it as sustainable long-term competitiveness."),
            ],
        ),
        gspec(
            "Multi-Step Causal Chain (因果推演链)",
            "A + 诱发 + B，进而导致 + C，最终引发 + D",
            "Links cascading mechanisms cleanly across a single lucid sentence in analytical reporting.",
            ("诱发", "进而", "演变为"),
            [
                ("沟通不畅诱发误解，进而演变为信任危机。", "Gōutōng búchàng yòufā wùhuì, jìn'ér yǎnbiàn wéi xìnrèn wēijī.", "Poor communication sparks misunderstanding, evolving into a trust crisis."),
                ("成本高企压缩利润空间，迫使企业加速转型。", "Chéngběn gāoqǐ yāsuō lìrùn kōngjiān, pòshǐ qǐyè jiāsù zhuǎnxíng.", "High costs squeeze margins, forcing firms to transform faster."),
            ],
        ),
        gspec(
            "Concessive-Adversative Frame (让步转折)",
            "虽不乏 + Merit，然亦难掩 + Limitation",
            "Balances praise and critique in a single authoritative sentence without sounding partisan.",
            ("不乏", "难掩", "局限"),
            [
                ("此作虽不乏亮点，然亦难掩结构松散之憾。", "Cǐ zuò suī bùfá liàngdiǎn, rán yì nányǎn jiégòu sōngsǎn zhī hàn.", "Though full of bright spots, the work still shows loose structure."),
                ("制度虽趋完善，执行层面仍存局限。", "Zhìdù suī qū wánshàn, zhíxíng céngmiàn réng cún júxiàn.", "Though rules have matured, execution still faces limits."),
            ],
        ),
        gspec(
            "Counterfactual Deduction (假设推演)",
            "设若 / 假使 + Counterfactual，势必 + Consequence",
            "Explores 'what might have happened / would happen' scenarios sharply in essays and debates.",
            ("设若", "假使", "倘使"),
            [
                ("假使当初未曾坚持，今日成果便无从谈起。", "Jiǎshǐ dāngchū wèicéng jiānchí, jīnrì chéngguǒ biàn wúcóng tánqǐ.", "Had we not persevered back then, today's results would not exist."),
                ("设若忽视底层基础，上层建筑终难稳固。", "Shèruò hūshì dǐcéng jīchǔ, shàngcéng jiànzhù zhōng nán wěngù.", "If the foundation is ignored, the superstructure cannot endure."),
            ],
        ),
        gspec(
            "Comparative Argumentation (对比论证)",
            "相较于 + Baseline A，B + 在…方面 + 更胜一筹",
            "Formal comparison scaffolding highlighting nuanced advantages across specified dimensions.",
            ("相较", "对比", "更胜一筹"),
            [
                ("相较于机械背诵，语境记忆显然更胜一筹。", "Xiāngjiào yú jīxiè bèisòng, yǔjìng jìyì xiǎnrán gèngshèngyìchóu.", "Compared with rote memorization, contextual recall clearly excels."),
                ("相较往年，今年的增速更趋稳健。", "Xiāngjiào wǎngnián, jīnnián de zēngsù gèng qū wěnjiàn.", "Compared with prior years, this year's growth is steadier."),
            ],
        ),
        gspec(
            "Quantitative & Trend Reporting (趋势量化)",
            "呈 + Adj + 态势 / 同比 + 增/降 + X%",
            "Essential vocabulary for briefing decks, economic summaries, and HSK 7–9 reading passages.",
            ("态势", "同比", "攀升"),
            [
                ("近年来离线工具需求呈稳步攀升态势。", "Jìnniánlái líxiàn gōngjù xūqiú chéng wěnbù pānshēng tàishì.", "Demand for offline tools has shown a steady upward trend."),
                ("第三季度活跃用户同比增长近三成。", "Dì-sān jìdù huóyuè yònghù tóngbǐ zēngzhǎng jìn sān chéng.", "Q3 active users rose nearly 30% year-on-year."),
            ],
        ),
    ],
}


def select_upper_grammar_notes(
    level: int,
    theme_key: str,
    chunk_entries: list[dict],
    grounded_examples: list[tuple[str, str, str]],
    usage_counts: dict[int, int],
    lesson_idx: int,
) -> list[dict]:
    bank = UPPER_GRAMMAR_BANK[level]
    chunk_text = " ".join(e["simplified"] for e in chunk_entries)
    chunk_set = {e["simplified"] for e in chunk_entries}

    def score_spec(idx: int) -> tuple[int, int, int, int]:
        spec = bank[idx]
        anchor_hits = sum(
            1 for a in spec["anchors"] if a in chunk_set or (len(a) >= 2 and a in chunk_text)
        )
        idiom_bonus = 1 if (theme_key == "idioms" and spec["idiom"]) else 0
        # Prefer anchor match & idiom alignment, then rotate least-used evenly.
        rotated = (idx - lesson_idx) % len(bank)
        return (-idiom_bonus, -anchor_hits, usage_counts[idx], rotated)

    ranked = sorted(range(len(bank)), key=score_spec)
    chosen_indices = ranked[:2]
    notes: list[dict] = []
    for pos, idx in enumerate(chosen_indices):
        usage_counts[idx] += 1
        spec = bank[idx]
        exs = list(spec["examples"])
        if pos == 0 and grounded_examples:
            existing_texts = {t for t, _, _ in exs}
            for gx in grounded_examples:
                if gx[0] not in existing_texts and len(gx[0]) >= 6:
                    exs.append(gx)
                    break
        notes.append(g(spec["title"], spec["pattern"], spec["explanation"], exs))
    return notes


def build_upper_level_lessons(
    entries: list[dict],
    phrases_by_word: dict[str, list[dict]],
    level: int,
    target_count: int,
) -> list[dict]:
    level_entries = sorted(
        (e for e in entries if e["hskLevel"] == level),
        key=lambda e: e["sourceOrder"],
    )
    total = len(level_entries)
    level_label = "7–9" if level == 7 else str(level)
    est_minutes = {4: 20, 5: 22, 6: 25, 7: 30}[level]

    theme_labels = {k: lbl for k, lbl, _ in UPPER_THEMES}
    buckets: dict[str, list[dict]] = {k: [] for k, _, _ in UPPER_THEMES}
    for e in level_entries:
        buckets[classify_upper_entry(e)].append(e)

    ordered_pool: list[tuple[str, dict]] = []
    for key, _, _ in UPPER_THEMES:
        bucket = buckets[key]
        bucket.sort(key=lambda e: (e["readings"][0].get("posTags") or "", e["sourceOrder"]))
        for e in bucket:
            ordered_pool.append((key, e))

    # Partition into exactly `target_count` balanced chunks while tracking each chunk's dominant theme
    base_size, rem = divmod(total, target_count)
    chunks: list[tuple[str, list[dict]]] = []
    cursor = 0
    for i in range(target_count):
        sz = base_size + (1 if i < rem else 0)
        slice_pairs = ordered_pool[cursor : cursor + sz]
        cursor += sz
        counts_in_slice: dict[str, int] = defaultdict(int)
        for theme_key, _ in slice_pairs:
            counts_in_slice[theme_key] += 1
        dominant_key = max(counts_in_slice.items(), key=lambda kv: kv[1])[0]
        chunks.append((dominant_key, [e for _, e in slice_pairs]))

    # Number repeated dominant themes sequentially (e.g., I, II, III or Part 1..)
    theme_totals: dict[str, int] = defaultdict(int)
    for key, _ in chunks:
        theme_totals[key] += 1
    theme_seen: dict[str, int] = defaultdict(int)
    grammar_usage: dict[int, int] = defaultdict(int)

    lessons: list[dict] = []
    for lesson_num, (theme_key, chunk_entries) in enumerate(chunks, start=1):
        theme_seen[theme_key] += 1
        part_num = theme_seen[theme_key]
        total_parts = theme_totals[theme_key]
        theme_name = theme_labels[theme_key]
        title = f"{theme_name} ({part_num}/{total_parts})" if total_parts > 1 else theme_name

        samples = [e["simplified"] for e in chunk_entries[:5]]
        summary = (
            f"Build HSK {level_label} fluency in {theme_name.lower()} with terms such as "
            + ", ".join(samples)
            + "."
        )

        objectives = [
            f"Recognize and recall all {len(chunk_entries)} HSK {level_label} entries in this {theme_name.lower()} unit.",
            f"Use core items like {samples[0]} and {samples[1]} accurately with proper collocations and tones.",
            "Master stroke order for newly introduced characters and verify comprehension in context.",
        ]

        # Collect up to 3 grounded contextual example sentences from Tatoeba phrases
        grounded_examples: list[tuple[str, str, str]] = []
        used_texts: set[str] = set()
        for e in chunk_entries:
            for ph in phrases_by_word.get(e["simplified"], []):
                txt = ph["chineseText"]
                if txt in used_texts:
                    continue
                used_texts.add(txt)
                grounded_examples.append((txt, ph["pinyinTone"], ph["englishTranslation"]))
                break
            if len(grounded_examples) >= 3:
                break

        notes = select_upper_grammar_notes(
            level,
            theme_key,
            chunk_entries,
            grounded_examples,
            grammar_usage,
            lesson_num - 1,
        )

        slug = f"hsk{level}-l{lesson_num:03d}" if level == 7 else f"hsk{level}-l{lesson_num:02d}"
        lessons.append({
            "slug": slug,
            "hskLevel": level,
            "lessonNumber": lesson_num,
            "title": title,
            "summary": summary,
            "estimatedMinutes": est_minutes,
            "objectives": objectives,
            "grammarNotes": notes,
            "entryRefs": [
                {
                    "hskLevel": level,
                    "sourceOrder": e["sourceOrder"],
                    "simplified": e["simplified"],
                }
                for e in chunk_entries
            ],
        })

    return lessons


def main() -> None:
    vocab = json.loads(VOCAB_PATH.read_text(encoding="utf-8"))["entries"]
    phrases_by_word = load_phrases_by_word()
    l1 = resolve_specs(vocab, L1_SPECS, 1)
    l2 = resolve_specs(vocab, L2_SPECS, 2)
    l3 = resolve_specs(vocab, L3_SPECS, 3)
    upper = [
        build_upper_level_lessons(vocab, phrases_by_word, lvl, cnt)
        for lvl, cnt in UPPER_LEVEL_COUNTS.items()
    ]

    all_lessons = l1 + l2 + l3 + [item for grp in upper for item in grp]
    seen_keys: set[tuple[int, int]] = set()
    counts_by_level = {1: 0, 2: 0, 3: 0, 4: 0, 5: 0, 6: 0, 7: 0}
    forbidden_titles = ("Collocation & Register", "Contextual Sentence Synthesis")
    for lesson in all_lessons:
        assert lesson["grammarNotes"], f"Missing grammar notes in {lesson['slug']}"
        if lesson["hskLevel"] >= 4:
            assert len(lesson["grammarNotes"]) >= 2, (
                f"Expected >= 2 authored grammar notes in {lesson['slug']}, got {len(lesson['grammarNotes'])}"
            )
        for note in lesson["grammarNotes"]:
            for bad in forbidden_titles:
                assert bad not in note["title"], f"Boilerplate grammar title '{note['title']}' in {lesson['slug']}"
        assert len(lesson["entryRefs"]) >= 10, f"Too few entries in {lesson['slug']}: {len(lesson['entryRefs'])}"
        for ref in lesson["entryRefs"]:
            key = (ref["hskLevel"], ref["sourceOrder"])
            assert key not in seen_keys, f"Duplicate entry assignment: {key}"
            seen_keys.add(key)
            counts_by_level[ref["hskLevel"]] += 1

    expected_counts = {1: 300, 2: 200, 3: 500, 4: 1000, 5: 1600, 6: 1800, 7: 5600}
    assert len(seen_keys) == 11000, f"Expected 11000 total entries, got {len(seen_keys)}"
    assert counts_by_level == expected_counts, f"Unexpected counts: {counts_by_level}"

    OUT_PATH.write_text(json.dumps({"lessons": all_lessons}, ensure_ascii=False, indent=2), encoding="utf-8")
    groups = [(1, l1), (2, l2), (3, l3), (4, upper[0]), (5, upper[1]), (6, upper[2]), (7, upper[3])]
    print(f"Generated {len(all_lessons)} lessons covering {len(seen_keys)} entries.")
    for lvl, grp in groups:
        sizes = [len(x["entryRefs"]) for x in grp]
        print(f"  Level {lvl}: {len(grp)} lessons, min={min(sizes)}, max={max(sizes)}, sum={sum(sizes)}")


if __name__ == "__main__":
    main()
