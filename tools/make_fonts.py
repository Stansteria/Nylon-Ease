#!/usr/bin/env python3
"""Build the Nylon Ease badge-style font (v0.8).

Latin/digits: Fredoka (rounded, thick strokes, like the NYLON
LITTLE DEVIL badge). Chinese: ZCOOL KuaiLe (站酷快乐体, same
playful rounded spirit). Both SIL OFL 1.1; sources + licences in
assets-src/fonts/. Merged into single TTFs (Fredoka first, so
Latin/digits render in Fredoka, Chinese in KuaiLe) so the same
files work everywhere including widget RemoteViews via
res/font/nylon.xml. KuaiLe subset: GB2312 level-1 hanzi +
surnames/campus terms + every character used in the app; rare
characters fall back to the system font at runtime, no tofu.

Outputs: res/font/nylon_regular.ttf, res/font/nylon_bold.ttf
"""
import glob, os, subprocess, sys, tempfile

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC = os.path.join(ROOT, "assets-src", "fonts")
OUT = os.path.join(ROOT, "res", "font")
os.makedirs(OUT, exist_ok=True)

chars = set()
for lead in list(range(0xA1, 0xAA)) + list(range(0xB0, 0xD8)):
    for trail in range(0xA1, 0xFF):
        try:
            chars.add(bytes([lead, trail]).decode("gb2312"))
        except UnicodeDecodeError:
            pass
for cp in range(0x20, 0x250):
    chars.add(chr(cp))
chars.update("，。、；：？！·—…「」『』《》〈〉【】（）％℃°±×÷≤≥≠≈←→↑↓↔✓✔✕✗●○◎★☆♥⚠＋－／＼｜～＠＃＄＆＊＾＿｀｛｝［］")
chars.update("一二三四五六七八九十百千万亿年月日时分秒周节课表程待办尼龙")
chars.update("赵钱孙李周吴郑王冯陈褚卫蒋沈韩杨朱秦尤许何吕施张孔曹严华金魏陶姜戚谢邹喻柏水窦章云苏潘葛奚范彭郎鲁韦昌马苗凤花方俞任袁柳酆鲍史唐费廉岑薛雷贺倪汤滕殷罗毕郝邬安常乐于时傅皮卞齐康伍余元卜顾孟平黄和穆萧尹姚邵湛汪祁毛禹狄米贝明臧计伏成戴谈宋茅庞熊纪舒屈项祝董梁杜阮蓝闵席季麻强贾路娄危江童颜郭梅盛林刁钟徐邱骆高夏蔡田樊胡凌霍虞万支柯昝管卢莫经房裘缪干解应宗丁宣贲邓郁单杭洪包诸左石崔吉钮龚程嵇邢滑裴陆荣翁荀羊於惠甄曲家封芮羿储靳汲邴糜松井段富巫乌焦巴弓牧隗山谷车侯宓蓬全郗班仰秋仲伊宫宁仇栾暴甘钭厉戎祖武符刘景詹束龙叶幸司韶郜黎蓟薄印宿白怀蒲邰从鄂索咸籍赖卓蔺屠蒙池乔阴胥能苍双闻莘党翟谭贡劳逄姬申扶堵冉宰郦雍却璩桑桂濮牛寿通边扈燕冀郏浦尚农温别庄晏柴瞿阎充慕连茹习宦艾鱼容向古易慎戈廖庾终暨居衡步都耿满弘匡国文寇广禄阙东欧殳沃利蔚越夔隆师巩厍聂晁勾敖融冷訾辛阚那简饶空曾毋沙乜养鞠须丰巢关蒯相查后荆红游竺权逯盖益桓公")
chars.update("港中文大学深圳广州国际校区南海教学楼图书馆宿舍食堂实验室机房体育馆田径场排球篮球足球羽毛乒乓游泳健身")
for pat in ("src/**/*.java", "res/**/*.xml", "test/*.txt", "README.md"):
    for path in glob.glob(os.path.join(ROOT, pat), recursive=True):
        with open(path, encoding="utf-8", errors="ignore") as f:
            chars.update(f.read())
chars = {c for c in chars if ord(c) >= 0x20 and c not in "\n\r\t"}
print("charset size:", len(chars))

with tempfile.NamedTemporaryFile("w", encoding="utf-8", delete=False, suffix=".txt") as tf:
    tf.write("".join(sorted(chars)))
    charset_file = tf.name

tmp = tempfile.mkdtemp(prefix="nylon-fonts-")
kuaile_sub = os.path.join(tmp, "kuaile-subset.ttf")
subprocess.run([sys.executable, "-m", "fontTools.subset",
                os.path.join(SRC, "ZCOOLKuaiLe-Regular.ttf"),
                "--text-file=%s" % charset_file,
                "--output-file=%s" % kuaile_sub,
                "--layout-features=*", "--name-IDs=*", "--name-legacy",
                "--notdef-glyph", "--notdef-outline",
                "--recommended-glyphs", "--no-hinting"], check=True)
print("kuaile subset", os.path.getsize(kuaile_sub), "bytes")

from fontTools.merge import Merger
from fontTools.ttLib import TTFont

JOBS = [("fredoka-v17-latin-500.ttf", "nylon_regular.ttf", "Regular"),
        ("fredoka-v17-latin-700.ttf", "nylon_bold.ttf", "Bold")]
for fredoka, out_name, style in JOBS:
    merged = Merger().merge([os.path.join(SRC, fredoka), kuaile_sub])
    name = merged["name"]
    for nid, val in [(1, "Nylon Ease"), (2, style),
                     (4, "Nylon Ease " + style),
                     (6, "NylonEase-" + style),
                     (16, "Nylon Ease"), (17, style)]:
        name.setName(val, nid, 3, 1, 0x409)
        name.setName(val, nid, 1, 0, 0)
    if "OS/2" in merged:
        merged["OS/2"].usWeightClass = 700 if style == "Bold" else 400
        if style == "Bold":
            merged["OS/2"].fsSelection |= 0x20
            merged["head"].macStyle |= 0x01
    out = os.path.join(OUT, out_name)
    merged.save(out)
    cmap = TTFont(out).getBestCmap()
    print(out_name, os.path.getsize(out), "bytes, cmap", len(cmap),
          "coverage AN0今天尼龙:", [ord(c) in cmap for c in "AN0今天尼龙"])
