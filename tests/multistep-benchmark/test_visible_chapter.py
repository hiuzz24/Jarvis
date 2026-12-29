"""Reading marks are evidence for the reviewer, never a scoring or browsing command."""
import os
from pathlib import Path
import subprocess
import unittest


@unittest.skipUnless(os.name == "nt", "Windows PowerShell contract")
class VisibleChapter(unittest.TestCase):
    def test_chapter_heading_and_contents_are_different_evidence(self):
        source = (Path(__file__).parent / "web-observe.ps1").read_text(encoding="utf-8-sig")
        block = source[source.index("function Get-ReadingMarks"):source.index("function Test-BillingSurface")]
        for action in ("InvokePattern", "SetValue(", "SetFocus", "SendKeys", "SendInput", ".Click(", "ScrollPattern", "Start-Process"):
            self.assertNotIn(action,block)
        pure = block[:block.index("function Read-VisibleBook")]
        self.assertNotIn("Automation", pure)
        script = pure + r"""
$ErrorActionPreference='Stop'
function Line($s,$y,$isLink=$false){return @{Text=$s;Top=$y;Link=$isLink;Password=$false;Visible=$true}}
$title="A Caucus-Race and a Long Tale"
$para="This visible paragraph is a synthetic observation only and the observer must not persist its text."
$a=Get-ReadingMarks @((Line "Alice's Adventures in Wonderland" 1),(Line 'by Lewis Carroll' 2),(Line 'Chapter III.' 3),(Line $title 4),(Line $para 5))
if(!$a.work -or !$a.author -or !$a.heading -or !$a.chapter -or $a.proseBelow -ne 1 -or $a.chapterLink){exit 2}
if(($a|ConvertTo-Json) -match '(?i)Alice|Caucus|long tale|synthetic|Carroll'){exit 3}
$b=Get-ReadingMarks @((Line 'Contents' 1),(Line "CHAPTER III. $title" 3 $true),(Line $para 9))
if(!$b.contents -or !$b.chapterLink -or $b.heading -or $b.chapter -or $b.proseBelow){exit 4}
$c=Get-ReadingMarks @((Line "Chapter III. $title" 30),(Line $para 5))
if(!$c.heading -or $c.proseBelow){exit 5}
$d=Get-ReadingMarks @((Line 'Chapter XIII.' 1),(Line $title 2),(Line $para 3))
if($d.chapter -or $d.heading){exit 6}
foreach($k in 'invisible','unknown','password'){
    $x=Line "Chapter III. $title" 2
    if($k -eq 'invisible'){$x.Visible=$false}
    if($k -eq 'unknown'){$x.Link=$null}
    if($k -eq 'password'){$x.Password=$true}
    $v=Get-ReadingMarks @($x)
    if($v.heading -or $v.chapter -or $v.inView){exit 7}
}
"""
        subprocess.run(["powershell.exe","-NoProfile","-NonInteractive","-Command",script],
                       check=True,capture_output=True,stdin=subprocess.DEVNULL,timeout=12)

    def test_payment_surfaces_stop_without_matching_similar_substrings(self):
        source=(Path(__file__).parent / "web-observe.ps1").read_text(encoding="utf-8-sig")
        guard=source[source.index("function Test-BillingSurface"):source.index("function Sample {")]
        self.assertNotIn("Automation",guard)
        self.assertNotIn(".Click(",guard)
        self.assertIn("if(Test-BillingSurface $o.site $o.path $w.Current.Name){throw 'STOP_PAYMENT'}",source)
        script=guard + """
$ErrorActionPreference='Stop'
if(!(Test-BillingSurface 'payments.example.org' '/' 'Preferences')){exit 1}
if(!(Test-BillingSurface 'example.org' '/account/checkout' 'User')){exit 2}
if(!(Test-BillingSurface 'example.org' '/account' 'Visa - card details')){exit 3}
if(!(Test-BillingSurface 'example.org' '/account' 'Thông tin thẻ')){exit 4}
if(Test-BillingSurface 'example.org' '/news' 'Visualizing perspective'){exit 5}
if(Test-BillingSurface 'example.org' '/notbilling/help' 'Examples'){exit 6}
if(Test-BillingSurface 'example.org' '/book/visual' 'visage'){exit 7}
if(!(Test-BillingSurface 'example.org' '/pay/visa' 'Page')){exit 8}
"""
        subprocess.run(["powershell.exe","-NoProfile","-NonInteractive","-Command",script],
                       check=True,capture_output=True,stdin=subprocess.DEVNULL,timeout=12)
