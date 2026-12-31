#!/bin/bash
# The Fold's four shapes at its own dp (the emulator can't go past 1920 px, so the density is lowered
# to match): cover 411×960 dp and main 859×896 dp, each upright and turned.
#
# The book is opened once, part way in, on the upright cover. Then the shape changes under it
# without reopening, as folding and turning do on the phone. After each change files/layout.json
# must show: the expected arrangement, a comfortable measure, no text over the spine, and the line
# that was being read still starting the left page (Dorso keeps your place by sentence).
PKG=com.cerniera.dorso
exec > >(tee walk.txt) 2>&1
adb install -r Dorso.apk
adb logcat -c
fail=0
crashed() { adb logcat -d | grep -A2 "FATAL EXCEPTION" | grep -q "Process: $PKG"; }
size() { adb shell wm size "$1x$2"; adb shell wm density 280; sleep 3; }
layout() { adb shell run-as $PKG cat files/layout.json 2>/dev/null; }

# The shelf, seeded with the sample read
size 719 1680
adb shell am start -W -n $PKG/.MainActivity --ez noguide true >/dev/null; sleep 5
adb exec-out screencap -p > shot-0-shelf.png

# Open the sample at character 2200 (the second section)
adb shell am start -W -n $PKG/.MainActivity --es open sample --es at 2200 >/dev/null; sleep 5
prev=$(layout); echo "opened: $prev"

check() {  # name expected-mode expected-closed
  sleep 2
  now=$(layout)
  adb exec-out screencap -p > "shot-$1.png"
  python3 - "$1" "$2" "$prev" "$now" "$3" <<'PY' || fail=1
import json, sys
name, want, a, b, shut = sys.argv[1:6]
try:
    old, new = json.loads(a), json.loads(b)
except Exception as e:
    print(f"::error::{name}: no layout ({e})"); sys.exit(1)
bad = []
if new["mode"] != want: bad.append(f"mode {new['mode']}, expected {want}")
if str(new.get("closed")) != shut: bad.append(f"closed {new.get('closed')}, expected {shut} (the cover screen shows the cover; the open phone reads)")
cpl = new["charsPerLine"]
if not 30 <= cpl <= 80: bad.append(f"{cpl} characters a line")
if new["textOverSpine"]: bad.append("text over the spine")
if new["textOverCutout"]: bad.append("text under the camera hole")
# The place: the old line's first character must now lie on the first line of the left page
o, n = old["offset"], new["offset"]
if not (n <= o <= n + int(cpl * 1.3)): bad.append(f"place moved: was at {o} ('{old['firstWords'][:24]}'), now page starts at {n} ('{new['firstWords'][:24]}')")
vw, vh = new["view"]
for r in new["text"]:
    if r[0] < 0 or r[1] < 0 or r[2] > vw or r[3] > vh: bad.append(f"text box {r} outside {vw}x{vh}")
msg = f"{name}: {new['mode']}, {new['pages']} pages, {cpl} a line, starts '{new['firstWords'][:30]}'"
print(("::error::" + msg + " | " + "; ".join(bad)) if bad else ("::notice::" + msg))
sys.exit(1 if bad else 0)
PY
  if crashed; then echo "::error::crash in $1"; fail=1; fi
  prev=$now
}
check cover-upright SINGLE True
size 1503 1568; check main-upright SIDE False
size 1568 1503; check main-turned SIDE False
size 1680 719;  check cover-turned SIDE True
size 719 1680;  check cover-again SINGLE True
offset() { layout | python3 -c "import json,sys; print(json.load(sys.stdin)['offset'])"; }
field() { layout | python3 -c "import json,sys; print(json.load(sys.stdin).get('$1'))"; }

# The cover screen is the cover: swipe through the twelve designs, each photographed. A held swipe is
# photographed as the cover turns over onto the next; a tap brings the hint to unfold. The place
# must not move: the book is shut.
b=$(offset)
adb logcat -c
for k in 1 2 3 4 5 6 7 8 9 10 11 12; do
  s0=$(field cover)
  adb exec-out screencap -p > "shot-cover-$s0.png"
  if [ $k = 2 ]; then
    adb shell input motionevent DOWN 680 1250
    for i in 1 2 3 4 5 6; do adb shell input motionevent MOVE $(( 680 - 60 * i )) $(( 1250 - 45 * i )); done
    sleep 0.4; adb exec-out screencap -p > shot-cover-turning.png
    adb shell input motionevent MOVE 40 950; adb shell input motionevent UP 40 950
  else
    adb shell input swipe 560 1100 40 1000 180
  fi
  sleep 1.6
  s1=$(field cover)
  if [ "$s1" != "$s0" ]; then echo "::notice::cover: design $s0 -> $s1"; else echo "::error::swipe did not change the cover ($s0)"; fail=1; fi
done
spot=$(adb logcat -d -s DorsoCover:I | grep -c "drawn on the spot")
if [ "$spot" = 0 ]; then echo "::notice::cover: all twelve were ready before the finger"; else echo "::warning::cover: $spot drawn while the finger waited: $(adb logcat -d -s DorsoCover:I | grep -o 'spot: .*' | paste -sd' ')"; fi
# Back: the cover before swings over from the spine under the finger, as a page does (24 Dec 2026).
# Drawn a little way and let go, it goes back; three quick flicks turn three covers, none dropped.
turned() { s1=$(field cover); if [ "$s1" = "$2" ]; then echo "::notice::cover $1: $3 -> $s1"; else echo "::error::cover $1: $3 -> $s1, wanted $2"; fail=1; fi; }
hold() {  # name y x-from x-hold x-to
  adb shell input motionevent DOWN $3 $2
  for i in 1 2 3 4 5 6; do adb shell input motionevent MOVE $(( $3 + ($4 - $3) * i / 6 )) $(( $2 - 8 * i )); done
  sleep 0.4; adb exec-out screencap -p > "shot-cover-$1.png"
  [ "$5" = "$4" ] || adb shell input motionevent MOVE $5 $2
  sleep 0.3; adb shell input motionevent UP $5 $2; sleep 1.6
}
s0=$(field cover); hold back 1250 130 480 690; turned back $(( (s0 + 11) % 12 )) $s0
s0=$(field cover); hold back-little 1250 130 200 200; turned "back, let go early" $s0 $s0
s0=$(field cover); hold forward-little 1250 600 520 520; turned "forward, let go early" $s0 $s0
s0=$(field cover)
adb shell "input swipe 600 1100 120 1060 70; input swipe 600 1100 120 1060 70; input swipe 600 1100 120 1060 70"; sleep 1.8
turned "three quick flicks" $(( (s0 + 3) % 12 )) $s0
adb shell input tap 360 900; sleep 0.5; adb exec-out screencap -p > shot-shut-hint.png
if [ "$(field closed)" = "True" ] && [ "$(offset)" = "$b" ]; then echo "::notice::the cover screen stays shut; place kept"; else echo "::error::the cover screen opened or the place moved (closed=$(field closed), $b -> $(offset))"; fail=1; fi
size 1680 719; sleep 2; adb exec-out screencap -p > shot-cover-turned.png
# The phone on its side: the standing book's covers turn too, both ways
s0=$(field cover); hold turned-forward 400 1050 700 380; turned "on its side, forward" $(( (s0 + 1) % 12 )) $s0
s0=$(field cover); hold turned-back 400 640 900 1060; turned "on its side, back" $(( (s0 + 11) % 12 )) $s0
if crashed; then echo "::error::crash on the cover"; fail=1; fi

# Unfolded: reading. Pages turn by hand only: a tap at the right edge must not turn the page
# (tapping to turn is an option, off unless chosen).
size 1503 1568; sleep 2
before=$(offset)
adb shell input tap 1400 800; sleep 1.5
after=$(offset)
if [ "$after" = "$before" ]; then echo "::notice::a tap did not turn the page (turning is by hand)"; else echo "::error::a tap turned the page ($before -> $after)"; fail=1; fi
sleep 4      # the tap brought the trim; let it sink

# The leaf: take the page by its edge, hold it part way over (photographed), then let it go.
# Past halfway it must fall over (forward: the place moves on; back: it moves back).
drag() {  # name y x-from x-hold x-to want(+/-)
  b=$(offset)
  adb shell input motionevent DOWN $3 $2
  n=6; for i in $(seq 1 $n); do adb shell input motionevent MOVE $(( $3 + ($4 - $3) * i / n )) $(( $2 - 160 * i / n )); done
  sleep 0.4; adb exec-out screencap -p > "shot-leaf-$1.png"
  adb shell input motionevent MOVE $5 $2
  adb shell input motionevent UP $5 $2
  sleep 2
  a=$(offset)
  if { [ "$6" = "+" ] && [ "$a" -gt "$b" ]; } || { [ "$6" = "-" ] && [ "$a" -lt "$b" ]; }; then echo "::notice::leaf $1: $b -> $a"
  else echo "::error::leaf $1 did not turn ($b -> $a, wanted $6)"; fail=1; fi
  if crashed; then echo "::error::crash turning $1"; fail=1; fi
}
drag main-back 800 60 620 1400 -
drag main-forward 800 1450 900 120 +
# At night too: the sheet must read as paper over the page
adb shell cmd uimode night yes; sleep 3
drag main-night 800 60 620 1400 -
adb shell cmd uimode night no; sleep 3

# Dog-ear: fold the right page's top corner down (photographed mid-fold): the page is marked;
# a tap on the fold smooths it out.
adb shell input motionevent DOWN 1495 14
for i in 1 2 3 4 5 6; do adb shell input motionevent MOVE $(( 1495 - 26 * i )) $(( 14 + 28 * i )); done
sleep 0.3; adb exec-out screencap -p > shot-dogear-folding.png
adb shell input motionevent UP 1339 182
sleep 1; adb exec-out screencap -p > shot-dogear.png
if [ "$(field marks)" = "1" ]; then echo "::notice::dog-ear: page marked"; else echo "::error::dog-ear did not mark the page (marks=$(field marks))"; fail=1; fi
adb shell input tap 1470 75; sleep 1      # below the status bar the top-edge drag brought in
if [ "$(field marks)" = "0" ]; then echo "::notice::dog-ear: a tap smoothed it out"; else echo "::error::tap on the fold did not unmark (marks=$(field marks))"; fail=1; fi
if crashed; then echo "::error::crash with the dog-ear"; fail=1; fi
# Selecting: a press held on a word near the right margin of a justified line must take that word,
# not its neighbour (27 Nov 2026: the layout's measures left justification out)
adb logcat -c
adb shell input swipe 1390 700 1390 700 900; sleep 1.5
adb exec-out screencap -p > shot-select.png
sel=$(adb logcat -d -s DorsoSelect:I | grep took | tail -1 | sed 's/.*DorsoSelect: //')
if [ -n "$sel" ]; then echo "::notice::select: $sel"; else echo "::warning::select: nothing taken"; fi
adb shell input tap 750 1540; sleep 1      # a tap off the selection lets it go
# Holding the line (17 Dec 2026): a press held on a word, then drawn along the line with the finger
# sinking 0.4 of a line, as a real hand does, must keep the selection on its own line. Photographed
# mid-drag for the loupe: a paper lens in a champagne bezel above the line.
adb logcat -c
lh=$(echo "$sel" | sed -n 's/.*line height \([0-9]*\).*/\1/p'); [ -z "$lh" ] && lh=40
sink=$(( lh * 4 / 10 ))
adb shell input motionevent DOWN 820 700; sleep 1.1
for i in 1 2 3 4 5 6; do adb shell input motionevent MOVE $(( 820 + 70 * i )) $(( 700 + sink * i / 6 )); done
sleep 0.4; adb exec-out screencap -p > shot-select-loupe.png
adb shell input motionevent UP $(( 820 + 420 )) $(( 700 + sink ))
sleep 1
held=$(adb logcat -d -s DorsoSelect:I | grep settled | tail -1 | sed 's/.*DorsoSelect: //')
a=$(echo "$held" | sed -n 's/^settled lines \([0-9]*\)-\([0-9]*\).*/\1/p'); b=$(echo "$held" | sed -n 's/^settled lines \([0-9]*\)-\([0-9]*\).*/\2/p')
if [ -z "$held" ]; then echo "::error::hold-the-line: nothing settled"; fail=1
elif [ "$a" = "$b" ]; then echo "::notice::hold-the-line (sank ${sink}px of ${lh}): $held"
else echo "::error::hold-the-line: the selection left its line when the finger sank ${sink}px of ${lh} ($held)"; fail=1; fi
if crashed; then echo "::error::crash drawing the selection on"; fail=1; fi
adb shell input tap 750 1540; sleep 1
adb shell input tap 700 60; sleep 1
adb exec-out screencap -p > shot-trim.png
adb shell input keyevent KEYCODE_BACK; sleep 2
adb exec-out screencap -p > shot-shelf-after.png

# Opened from the widget the book is alone in its task. The spine, Back and Shelf must all close it
# onto the shelf, never onto the home screen.
front() { adb shell dumpsys activity activities | grep -m1 -E "topResumedActivity|mResumedActivity" | tr -d '\r'; }
wh=$(adb shell wm size | tr -d '\r' | awk -F': ' '/Override/{print $2}'); [ -z "$wh" ] && wh=$(adb shell wm size | tr -d '\r' | awk -F': ' '{print $2}')
cx=$(( ${wh%x*} / 2 )); cy=$(( ${wh#*x} / 2 ))
for how in spine back; do
  adb shell am start -W -n $PKG/.MainActivity --es lone sample >/dev/null; sleep 4
  if ! front | grep -q ReaderActivity; then echo "::error::lone book did not open ($(front))"; fail=1; continue; fi
  if [ $how = spine ]; then adb shell input tap $cx $cy; else adb shell input keyevent KEYCODE_BACK; fi
  sleep 2
  if front | grep -q "MainActivity"; then echo "::notice::from the widget, $how closes the book onto the shelf"
  else echo "::error::from the widget, $how left the shelf ($(front))"; fail=1; fi
  adb exec-out screencap -p > shot-lone-$how.png
done

# A real Medium link, shared in. Medium answers a plain download with 403 (Cloudflare), so this
# goes through the hidden browser. A data-centre runner can be challenged harder than a phone, so a
# miss is a warning; a crash still fails the run.
MEDIUM="https://medium.com/change-your-mind/doing-nothing-09c8f365bff1"
adb shell am start -W -n $PKG/.MainActivity -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT "$MEDIUM" >/dev/null
got=""
for i in $(seq 1 40); do
  sleep 2
  got=$(adb shell "run-as $PKG sh -c 'grep -l medium.com files/reads/*.json'" 2>/dev/null | grep -v sample | tr -d '\r' | head -1)
  [ -n "$got" ] && break
done
adb exec-out screencap -p > shot-medium.png
if [ -n "$got" ]; then
  words=$(adb shell "run-as $PKG cat $got" | python3 -c "import json,sys; a=json.load(sys.stdin); print(a.get('title',''), '|', sum(len(b.get('t','').split()) for b in a.get('blocks',[])), 'words,', sum(len(b.get('l',[])) for b in a.get('blocks',[])), 'links')" 2>/dev/null)
  echo "::notice::Medium read saved: $words"
else
  echo "::warning::Medium read not saved within 80 s (see shot-medium.png)"
fi
adb shell input keyevent KEYCODE_BACK; sleep 1

# Signing in: the shelf lists the accounts; the New York Times sign-in page opens inside Dorso
adb shell am start -W -n $PKG/.MainActivity >/dev/null; sleep 3
adb shell input swipe 360 1400 360 300 300; sleep 1
adb exec-out screencap -p > shot-accounts.png
adb shell am start -W -n $PKG/.MainActivity --es signin nyt >/dev/null; sleep 10
adb exec-out screencap -p > shot-signin.png
if adb shell dumpsys activity activities | grep -q "SignInActivity"; then echo "::notice::sign-in page opened"; else echo "::warning::sign-in page not in front"; fi
adb shell input keyevent KEYCODE_BACK; sleep 1; adb shell input keyevent KEYCODE_BACK; sleep 1

# Tavole (12 Dec 2026): pictures as plates. The sample's frontispiece, and its second plate under
# its tissue; the tissue taken by its fore-edge and turned by hand (photographed lifting, the plate
# showing through it); the plate uncovered. The place in the text must not move on a plate's
# leaves, and the plate must stay open through night and a turn of the phone.
size 1503 1568
adb shell am start -W -n $PKG/.MainActivity --es open sample --es plate 1 >/dev/null; sleep 5
adb exec-out screencap -p > shot-plate-frontispiece.png
adb shell input keyevent KEYCODE_BACK; sleep 2
adb shell am start -W -n $PKG/.MainActivity --es open sample --es plate 2 >/dev/null; sleep 5
adb exec-out screencap -p > shot-plate-tissue.png
if [ "$(field onPlate)" = "2:tissue" ]; then echo "::notice::plate 2 opens under its tissue"; else echo "::error::plate 2 not under its tissue (onPlate=$(field onPlate))"; fail=1; fi
b=$(offset)
adb shell input motionevent DOWN 1440 1250
for i in 1 2 3 4 5 6; do adb shell input motionevent MOVE $(( 1440 - 90 * i )) $(( 1250 - 40 * i )); done
sleep 0.4; adb exec-out screencap -p > shot-plate-lifting.png
adb shell input motionevent MOVE 120 1010; adb shell input motionevent UP 120 1010
sleep 2; adb exec-out screencap -p > shot-plate.png
if [ "$(field onPlate)" = "2:plate" ]; then echo "::notice::the tissue turned: plate 2 uncovered"; else echo "::error::the tissue did not turn (onPlate=$(field onPlate))"; fail=1; fi
if [ "$(offset)" = "$b" ]; then echo "::notice::the place in the text kept on the plate ($b)"; else echo "::error::the place moved on a plate ($b -> $(offset))"; fail=1; fi
adb shell cmd uimode night yes; sleep 3; adb exec-out screencap -p > shot-plate-night.png
adb shell cmd uimode night no; sleep 3
size 1568 1503; sleep 2; adb exec-out screencap -p > shot-plate-turned.png
if [ "$(field onPlate)" = "2:plate" ]; then echo "::notice::the plate stays open through a turn"; else echo "::error::the plate closed on a turn (onPlate=$(field onPlate))"; fail=1; fi
if crashed; then echo "::error::crash on the plates"; fail=1; fi
adb shell input keyevent KEYCODE_BACK; sleep 2
size 1503 1568

# Postille (31 Dec 2026): the article's links as numbered notes in the outer margin. Open the sample
# where three stand on neighbouring lines; every number must lie on the page, clear of the text and of
# its neighbours. A tap on one opens its slip; Copy, then Shelve (a real page, over the network); the
# slip stays through night and a turn; a tap elsewhere puts it away; Marks lists them.
size 1503 1568
adb shell run-as $PKG cat files/reads/sample.json > sample.json
at=$(python3 - <<'PY'
import json
a=json.load(open('sample.json')); n=len(a['title'])+1+len('  ·  '.join(x for x in (a['site'],a['byline']) if x))+1+1; first=True
for b in a['blocks']:
    if b['k']==3: continue
    if b['t'].startswith('Dorso does not browse'): break
    n += len(b['t'])+1 + (1 if b['k']==1 else 0) - (1 if first and b['k']==0 else 0)
    if b['k']==0: first=False
print(n)
PY
)
adb shell am start -W -n $PKG/.MainActivity --es open sample --es at $at >/dev/null; sleep 5
adb exec-out screencap -p > shot-links.png
margins() {  # name
  layout | python3 -c "
import json,sys
d=json.load(sys.stdin); L=d['linksHere']; T=d['text']; vw,vh=d['view']; bad=[]
for n,x,y,l,r in L:
    if l<0 or r>vw or y<0 or y>vh: bad.append(f'{n} off the page')
    if any(l<t[2] and r>t[0] for t in T): bad.append(f'{n} over the text')
for a in L:
    for b in L:
        if a[0]<b[0] and abs(a[1]-b[1])<40 and abs(a[2]-b[2])<20: bad.append(f'{a[0]} and {b[0]} touch')
print(('::error::' if bad or not L else '::notice::')+f'links $1: {d[\"links\"]} in the read, here {[x[0] for x in L]} '+'; '.join(bad)); sys.exit(1 if bad or not L else 0)" || fail=1
}
margins main
spot() { layout | python3 -c "import json,sys; L=json.load(sys.stdin)['linksHere']; print(*([x[1:3] for x in L if x[0]==$1] or [L[0][1:3]])[0])"; }
press() {  # a button on the slip, by its words
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; adb shell cat /sdcard/ui.xml > ui.xml
  xy=$(python3 -c "
import re,sys
m=re.search(r'text=\"$1\"[^>]*bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"',open('ui.xml').read())
print((int(m[1])+int(m[3]))//2,(int(m[2])+int(m[4]))//2) if m else sys.exit(1)") || { echo "::error::links: no $1 on the slip"; fail=1; return 1; }
  adb shell input tap $xy; sleep 1
}
n0=$(layout | python3 -c "import json,sys; print(json.load(sys.stdin)['linksHere'][0][0])")
adb shell input tap $(spot $n0); sleep 1.2; adb exec-out screencap -p > shot-links-open.png
if [ "$(field openLink)" = "$n0" ]; then echo "::notice::links: a tap opened note $n0"; else echo "::error::links: tapped $n0, open $(field openLink)"; fail=1; fi
n1=$(( n0 + 2 )); adb shell input tap $(spot $n1); sleep 1.2; adb exec-out screencap -p > shot-links-third.png
if [ "$(field openLink)" = "$n1" ]; then echo "::notice::links: straight on to note $n1"; else echo "::error::links: tapped $n1, open $(field openLink)"; fail=1; fi
press Copy; adb exec-out screencap -p > shot-links-copied.png
adb shell cmd uimode night yes; sleep 3; adb exec-out screencap -p > shot-links-night.png
size 1568 1503; sleep 2; adb exec-out screencap -p > shot-links-turned.png
if [ "$(field openLink)" = "$n1" ]; then echo "::notice::links: the slip kept through night and a turn"; else echo "::error::links: the slip went (open $(field openLink))"; fail=1; fi
adb shell cmd uimode night no; sleep 2; size 1503 1568
b=$(offset); adb shell input tap 400 1100; sleep 1
if [ "$(field openLink)" = "0" ] && [ "$(offset)" = "$b" ]; then echo "::notice::links: a tap on the page put the slip away"; else echo "::error::links: slip still open ($(field openLink)) or the place moved"; fail=1; fi
# The last link (Marginalia, on Wikipedia) from the list under Marks, and onto the shelf
adb shell input tap 700 60; sleep 1; press Marks; sleep 1; adb exec-out screencap -p > shot-links-list.png
adb shell input keyevent KEYCODE_BACK; sleep 1
adb shell input keyevent KEYCODE_BACK; sleep 2
adb shell am start -W -n $PKG/.MainActivity --es open sample --es at $at >/dev/null; sleep 5
last=$(field links); adb shell input tap $(spot $last); sleep 1; adb exec-out screencap -p > shot-links-last.png
reads() { adb shell "run-as $PKG sh -c 'ls files/reads | wc -l'" | tr -d ' \r'; }
r0=$(reads); press Shelve; adb exec-out screencap -p > shot-links-shelving.png
for i in $(seq 1 30); do [ "$(reads)" -gt "$r0" ] && break; sleep 2; done
sleep 2; adb exec-out screencap -p > shot-links-shelved.png
if [ "$(reads)" -gt "$r0" ]; then
  echo "::notice::links: a linked page went onto the shelf"
  press Read; sleep 4; adb exec-out screencap -p > shot-links-read.png; margins "in a real page"
  adb shell input keyevent KEYCODE_BACK; sleep 2
  if [ "$(field links)" = "$last" ] || adb shell dumpsys activity activities | grep -E "topResumedActivity|mResumedActivity" | grep -q ReaderActivity; then echo "::notice::links: Back returns to the read you left"; else echo "::error::links: Back did not return to the read"; fail=1; fi
  # A read from before Postille: the same one with its links taken out of its file, a mark made on it.
  # Marks offers to bring them back; the place, the mark and every word must stay as they were.
  adb shell input keyevent KEYCODE_BACK; sleep 2
  f=$(adb shell "run-as $PKG sh -c 'grep -l Marginalia files/reads/*.json'" | tr -d '\r' | grep -v sample | head -1); id=$(basename "$f" .json)
  [ -n "$f" ] || { echo "::error::links: the shelved read's file wasn't found"; exit 1; }
  adb shell run-as $PKG cat "$f" > old.json
  python3 - <<'PY'
import json
a=json.load(open('old.json')); a.pop('linked',None); a['notes']=[[900,960,0]]; a['offset']=850; a['progress']=.2
for b in a['blocks']: b.pop('l',None)
json.dump(a,open('old2.json','w'))
PY
  adb push old2.json /data/local/tmp/old2.json >/dev/null; adb shell chmod 644 /data/local/tmp/old2.json
  adb shell "run-as $PKG sh -c 'cat /data/local/tmp/old2.json > $f'"
  adb shell am start -W -n $PKG/.MainActivity --es read "$id" >/dev/null; sleep 5
  l0=$(field links); o0=$(offset)
  adb shell input tap 700 60; sleep 1; press Marks; sleep 1; adb exec-out screencap -p > shot-links-old.png
  press "Bring back its links"
  for i in $(seq 1 20); do sleep 2; [ "$(field links)" -gt 0 ] && break; done
  sleep 1; adb exec-out screencap -p > shot-links-back.png
  same=$(adb shell run-as $PKG cat "$f" > new.json; python3 -c "
import json
a,b=json.load(open('old2.json')),json.load(open('new.json'))
print([x['t'] for x in a['blocks']]==[x['t'] for x in b['blocks']] and a['notes']==b['notes'])")
  if [ "$l0" = 0 ] && [ "$(field links)" -gt 50 ] && [ "$(offset)" = "$o0" ] && [ "$same" = True ]; then echo "::notice::links: an older read got its $(field links) links back; words, mark and place kept"
  else echo "::error::links: older read: $l0 -> $(field links) links, place $o0 -> $(offset), words and marks kept: $same"; fail=1; fi
else echo "::warning::links: the linked page wasn't shelved within 60 s"; fi
if crashed; then echo "::error::crash in the links"; fail=1; fi
adb shell input keyevent KEYCODE_BACK; sleep 2

# Every jacket side by side: the sample by day, a long title by night, a read with no author or site
adb shell am start -W -n $PKG/.MainActivity --es jackets all >/dev/null; sleep 15
for n in day long bare; do adb exec-out run-as $PKG cat files/jackets-$n.png > shot-jackets-$n.png 2>/dev/null; head -c 4 shot-jackets-$n.png | grep -q PNG || { echo "::error::jackets sheet $n missing"; fail=1; }; done

# On the nightstand: the widget drawn at a matrix of sizes (portrait, landscape, square, small, large;
# cover and main screen sizes) in three finishes over a wallpaper-like ground, each kept as drawn
# The family's size matrix (Kit Grammar, 22 Nov 2026), the same sizes Fold Widgets draws
SIZES="192x164+255x164+255x267+255x361+128x267+177x226+177x300+177x480+385x226+385x480+560x300+300x120+110x110+72x360+96x380+130x420+72x200+340x170+248x184+260x260+430x536"
adb shell am start -W -n $PKG/.MainActivity --es nightstand "$SIZES" >/dev/null; sleep 14
n=0
for f in vetro carbonio avorio; do for sz in ${SIZES//+/ }; do
  adb exec-out run-as $PKG cat files/nightstand-$f-$sz.png > "shot-nightstand-$f-$sz.png" 2>/dev/null
  if head -c 4 "shot-nightstand-$f-$sz.png" | grep -q PNG; then n=$((n+1)); else rm -f "shot-nightstand-$f-$sz.png"; fi
done; done
if [ $n -eq $((3 * $(echo "$SIZES" | tr + "\n" | wc -l))) ]; then echo "::notice::nightstand drawn at every size in 3 finishes"; else echo "::error::nightstand drawn $n: some sizes are missing"; fail=1; fi
for sz in 72x200 72x360 96x380 130x420 128x267 177x300 248x184 340x170 260x260 430x536; do adb exec-out run-as $PKG cat files/nightstand-long-$sz.png > "shot-nightstand-long-$sz.png" 2>/dev/null; done
adb exec-out run-as $PKG cat files/preview_nightstand.png > shot-preview-nightstand.png 2>/dev/null
adb shell am broadcast -a android.appwidget.action.APPWIDGET_UPDATE -n $PKG/.Nightstand --eia appWidgetIds 1 >/dev/null; sleep 2

# Zibaldone (17 Dec 2026): the commonplace book. Two passages marked on the sample (a highlight and a
# pencil line overlapping read as one passage, and a second highlight): the shelf shows the book
# first; the book opens with two entries carrying their marks; a passage opens at its line in the
# sample, drawn to the eye; the sample taken off the shelf leaves both passages kept in the book.
size 1503 1568
zcount() { adb shell run-as $PKG cat files/zibaldone.json 2>/dev/null | grep -o '"id"' | wc -l | tr -d ' '; }
zgone() { adb shell run-as $PKG cat files/zibaldone.json 2>/dev/null | grep -o '"gone":true' | wc -l | tr -d ' '; }
adb shell am start -W -n $PKG/.MainActivity --es mark "2205-2330:0,2300-2400:1,3000-3120:0" >/dev/null; sleep 4
adb exec-out screencap -p > shot-zibaldone-shelf.png
if [ "$(zcount)" = "2" ]; then echo "::notice::zibaldone: three marks gathered as two passages"; else echo "::error::zibaldone: wanted 2 passages, found $(zcount)"; fail=1; fi
adb shell am start -W -n $PKG/.MainActivity --es open zibaldone >/dev/null; sleep 5
adb exec-out screencap -p > shot-zibaldone-book.png
if [ "$(field entries)" = "2" ] && [ "$(field notes)" = "3" ]; then echo "::notice::zibaldone: the book holds 2 entries, their 3 marks drawn"; else echo "::error::zibaldone book: entries=$(field entries) notes=$(field notes)"; fail=1; fi
adb shell cmd uimode night yes; sleep 3; adb exec-out screencap -p > shot-zibaldone-night.png
adb shell cmd uimode night no; sleep 2
size 1680 719; sleep 3; adb exec-out screencap -p > shot-zibaldone-cover.png
size 1503 1568
adb shell input keyevent KEYCODE_BACK; sleep 2
adb shell am start -W -n $PKG/.MainActivity --es open zibaldone --ei passage 1 >/dev/null; sleep 1.2
adb exec-out screencap -p > shot-zibaldone-opened.png
sleep 3
bk=$(layout | python3 -c "import json,sys; b=json.load(sys.stdin).get('beckon'); print(b[0] if b else '')" 2>/dev/null)
off=$(offset)
if [ "$bk" = "2205" ] && [ -n "$off" ] && [ "$off" -le 2205 ]; then echo "::notice::zibaldone: passage 1 opened at its line ($off), drawn to the eye"; else echo "::error::zibaldone: passage 1 not opened at its line (beckon=$bk offset=$off)"; fail=1; fi
adb shell input keyevent KEYCODE_BACK; sleep 2
if adb shell dumpsys activity activities | grep -E "topResumedActivity|mResumedActivity" | grep -q ReaderActivity; then echo "::notice::zibaldone: Back returns to the book"; else echo "::error::zibaldone: Back did not return to the book"; fail=1; fi
adb shell input keyevent KEYCODE_BACK; sleep 2
adb shell am start -W -n $PKG/.MainActivity --es remove sample >/dev/null; sleep 3
adb exec-out screencap -p > shot-zibaldone-shelf-after.png
if [ "$(zcount)" = "2" ] && [ "$(zgone)" = "2" ]; then echo "::notice::zibaldone: the sample removed, both passages kept"; else echo "::error::zibaldone after removal: passages=$(zcount) kept=$(zgone)"; fail=1; fi
adb shell am start -W -n $PKG/.MainActivity --es open zibaldone >/dev/null; sleep 4
adb exec-out screencap -p > shot-zibaldone-kept.png
if [ "$(field entries)" = "2" ]; then echo "::notice::zibaldone: kept passages still in the book"; else echo "::error::zibaldone: kept entries=$(field entries)"; fail=1; fi
if crashed; then echo "::error::crash in Zibaldone"; fail=1; fi
adb shell input keyevent KEYCODE_BACK; sleep 1

if crashed; then echo "::error::Dorso crashed"; fail=1; fi
{ echo "Dorso log"; adb logcat -d -s AndroidRuntime:E; } > app-log.txt
adb shell wm size reset; adb shell wm density reset
exit $fail
