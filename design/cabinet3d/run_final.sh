#!/bin/bash
# возобновляемый рендер: каждый кадр отдельно, готовые пропускаются
cd "$(dirname "$0")"; O=$(pwd)/final; mkdir -p $O
one() { # shot samples outfile
  [ -f "$O/$3.png" ] && return
  blender -b --python scene.py -- $O 1.0 $2 $1 >> final.log 2>&1
}
one open:112:lamp 160 open_112_lamp
one open:112 160 open_112
for i in 1 2 3 4 5 6 7; do one gears:$i 160 gears_$i; done
for a in 8 20 34 48 62 76 90 102; do one open:$a 110 $(printf "open_%03d" $a); done
for a in 12 15 18 21 24; do one dead:$a 110 $(printf "dead_%03d" $a); done
echo ALLDONE >> final.log
