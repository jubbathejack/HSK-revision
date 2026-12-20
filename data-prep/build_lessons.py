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

        pos_counts: dict[str, int] = defaultdict(int)
        for e in chunk_entries:
            pos = (e["readings"][0].get("posTags") or "word").lower()
            pos_counts[pos] += 1

        objectives = [
            f"Recognize and recall all {len(chunk_entries)} HSK {level_label} entries in this {theme_name.lower()} unit.",
            f"Use core items like {samples[0]} and {samples[1]} accurately with proper collocations and tones.",
            "Master stroke order for newly introduced characters and verify comprehension in context.",
        ]

        # Collect up to 2 grounded contextual example sentences from Tatoeba phrases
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

        if not grounded_examples:
            e0 = chunk_entries[0]
            r0 = e0["readings"][0]
            grounded_examples.append((e0["simplified"], r0["pinyinTone"], r0["fullDefinition"]))

        if theme_key == "idioms":
            notes = [
                g(
                    f"HSK {level_label} Idioms & Compact Expressions",
                    "Four-Character Idiom (成语) / Formal Predicate or Modifier",
                    "Chinese idioms condense historical or metaphorical meaning into fixed four-syllable blocks. Observe whether each idiom functions as a predicate verb, adverbial modifier (with 地), or attributive modifier (with 的).",
                    grounded_examples[:2],
                )
            ]
        else:
            focus_a = chunk_entries[0]
            focus_b = chunk_entries[min(1, len(chunk_entries) - 1)]
            notes = [
                g(
                    f"{theme_name}: Collocation & Register",
                    f"{focus_a['simplified']} ({focus_a['readings'][0]['pinyinTone']}) · {focus_b['simplified']} ({focus_b['readings'][0]['pinyinTone']})",
                    f"At HSK {level_label}, pay attention to part-of-speech shifts and formal vs. spoken register when pairing {theme_name.lower()} vocabulary with objects, complements, and clause connectors.",
                    grounded_examples[:2],
                )
            ]
            if len(grounded_examples) >= 3:
                notes.append(
                    g(
                        "Contextual Sentence Synthesis",
                        "Topic / Subject + Adverbial + Verb Phrase / Complement",
                        "Trace how words from this unit combine with time, aspect, or degree markers in natural Mandarin sentences.",
                        [grounded_examples[2]],
                    )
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
    for lesson in all_lessons:
        assert lesson["grammarNotes"], f"Missing grammar notes in {lesson['slug']}"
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
