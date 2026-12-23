#!/bin/sh
# Runs the tests against build/symbolon, a few at a time, and shows what went wrong.
#
#     ./tests/run.sh                   everything
#     ./tests/run.sh saving calls      only these groups of features.py
cd "$(dirname "$(readlink -f "$0")")/.." || exit 1
out=$(mktemp -d)
groups=${*:-$(python3 -c 'import re; print(*re.findall(r"\w+", re.search(r"GROUPS = \[(.*?)\]", open("tests/features.py").read(), re.S)[1]))')}

{
    if [ $# = 0 ]; then
        echo "tests/phone.py build/symbolon"
        echo "tests/channel.py build/symbolon"
    fi
    for group in $groups; do
        echo "tests/features.py build/symbolon $group"
    done
} | xargs -P 5 -I{} sh -c 'name=$(echo "$1" | tr -c "a-z_\n" -); timeout 90 python3 $1 >"$2/$name" 2>&1 || touch "$2/$name.failed"' sh {} "$out"

for file in "$out"/*; do
    case $file in *.failed) continue ;; esac
    if [ -e "$file.failed" ]; then
        echo "--- $(basename "$file")"
        grep -v "^  ok  " "$file"
    fi
done
echo "$(cat "$out"/* | grep -c "^  ok  ") checks fine, $(cat "$out"/* | grep -c "^FAILED") failed"
failed=$(find "$out" -name "*.failed" | wc -l)
rm -r "$out"
[ "$failed" = 0 ]
