#!/usr/bin/env python3
"""在仓库根目录运行，无需 Android SDK 或第三方库。"""
import re
import sqlite3
import xml.etree.ElementTree as ET
from pathlib import Path

SRC = Path(__file__).resolve().parents[1] / "app/src"
DATA = SRC / "main/kotlin/com/looker/droidify/data"
TRADITIONAL = set(
    "與機載題體軟訊網檔設預連結資應戶頁雲開發動遊戲學書寫畫樂圖視頻語錄數據庫個裝備務傳輸區類標簡轉換"
    "顯選擇還檢儲認權聯絡導覽訂閱刪關閉時鐘間計劃單擊運遠製進階尋碼無線啟樣變離隱驗證給讀購買幣評價問"
    "錯誤實際執瀏處響頭過濾準則獲掃"
)
errors = []


def scan(path, text):
    found = TRADITIONAL.intersection(text)
    if found:
        errors.append(f"{path}: {''.join(sorted(found))}")


for source in SRC.iterdir():
    if source.name.lower().endswith("test"):
        continue
    for folder in (source / "res").glob("values*"):
        if re.search(r"-(?:[a-z]{2,3}|b\+[^-]+)(?:-|$)", folder.name) and folder.name != "values-zh-rCN":
            errors.append(str(folder))
        for xml in folder.glob("*.xml"):
            for item in ET.parse(xml).getroot():
                if item.tag in {"string", "plurals", "array", "string-array"}:
                    scan(xml, "".join(item.itertext()))
    for path in source.rglob("*"):
        if path.suffix not in {".kt", ".java"}:
            continue
        code = path.read_text()
        if path == DATA / "ChineseText.kt":
            code = re.sub(r'"[^"]+" to ', '', code)  # 输入词典允许繁体
        scan(path, re.sub(r"/\*.*?\*/", "", code, flags=re.S))

if errors:
    raise SystemExit("\n".join(errors))

# 直接执行 Room 的分类 SQL，避免在测试里复制排序规则。
dao = (DATA / "local/dao/RepoDao.kt").read_text()
order = dao.split('const val LOCALE_ORDER = """')[1].split('"""')[0]
sql = "SELECT category.defaultName" + dao.split("SELECT category.defaultName")[1].split('"""')[0]
sql = sql.replace("$LOCALE_ORDER", order)
db = sqlite3.connect(":memory:")
db.executescript("""
CREATE TABLE category(defaultName, locale, name);
CREATE TABLE category_app_relation(defaultName);
CREATE TABLE category_repo_relation(defaultName, id);
CREATE TABLE repository(id, address);
INSERT INTO category_app_relation VALUES ('Custom');
""")
for tag, expected in [
    ("en-US", "English"), ("zh-HK", "繁體"), ("zh", "中文"),
    ("zh-SG", "新加坡"), ("zh-Hans", "简体"), ("zh_CN", "大陆"),
    ("zh-TW", "大陆"), ("zh-Hant", "大陆"), ("zh-MO", "大陆"),
]:
    value = "下載" if tag in {"zh-TW", "zh-Hant", "zh-MO"} else expected
    db.execute("INSERT INTO category VALUES ('Custom', ?, ?)", (tag, value))
    assert db.execute(sql, {"shippedAddresses": "repo"}).fetchall() == [("Custom", expected, 0)], tag

names = (DATA / "CategoryNames.kt").read_text()
for key in ("DNS & Hosts", "VPN & Proxy", "Download", "Theming", "Clipboard", "Code & Forge",
            "Office", "Snapshot", "Multimedia"):
    assert re.search(rf'"{re.escape(key)}" -> "[^"]*[一-鿿]', names), key
print("简中资源、源码文案、分类语言优先级和显示名核验通过")
