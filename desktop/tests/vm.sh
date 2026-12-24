#!/bin/bash
# Runs a command in a small virtual machine with the kernel and the programs of this computer, but as root and without its devices and files.
# That is where the camera device can be tried: it needs a kernel module, and nobody has to load that on the real system for a test.
#
#     tests/vm.sh python3 tests/features.py build/symbolon device_camera
#
# Needs qemu, /dev/kvm, and the module v4l2loopback for the running kernel. The programs in /usr and this project can only be read there.
set -e
project=$(dirname "$(dirname "$(readlink -f "$0")")")
kernel=$(uname -r)
image=/boot/vmlinuz-$(echo "$kernel" | cut -d. -f1,2)-x86_64
[ -e "$image" ] || image=/usr/lib/modules/$kernel/vmlinuz
work=$(mktemp -d)
trap 'rm -r "$work"' EXIT
root=$work/root
mkdir -p "$root"/{usr/bin,usr/lib,proc,sys,dev,run,tmp,etc,root,project,modules}
ln -s usr/bin "$root/bin"
ln -s usr/bin "$root/sbin"
ln -s usr/lib "$root/lib"
ln -s usr/lib "$root/lib64"

# what is needed before /usr is there
for program in bash mount insmod mkdir; do
    path=$(readlink -f "$(command -v $program)")
    cp "$path" "$root/usr/bin/$program"
    ldd "$path" | grep -o '/[^ ]*' | while read -r library; do cp -Ln "$library" "$root/usr/lib/"; done
done
number=100
for module in 9pnet_virtio 9p overlay; do
    modprobe --show-depends $module | awk '/insmod/{print $2}'
done | awk '!seen[$0]++' | while read -r file; do
    number=$((number + 1))
    zstd -dqc "$file" >"$root/modules/$number-$(basename "${file%.zst}")"
done

printf 'root:x:0:0::/tmp:/bin/bash\nnobody:x:65534:65534::/:/bin/false\n' >"$root/etc/passwd"
printf 'root:x:0:\nvideo:x:985:\n' >"$root/etc/group"
echo '127.0.0.1 localhost' >"$root/etc/hosts"
printf '%q ' "$@" >"$root/command"
cat >"$root/init" <<'END'
#!/bin/bash
export PATH=/usr/bin HOME=/tmp LANG=C.UTF-8 TERM=dumb
mount -t proc proc /proc
mount -t sysfs sys /sys
mount -t devtmpfs dev /dev
for module in /modules/*; do insmod "$module"; done
mkdir -p /dev/shm /mnt
mkdir /real /changes
mount -t 9p -o trans=virtio,version=9p2000.L,ro,cache=loose,msize=1048576 usr /real
mount -t tmpfs changes /changes
mkdir /changes/new /changes/work
# what is written to /usr only exists in here
mount -t overlay -o lowerdir=/real,upperdir=/changes/new,workdir=/changes/work usr /usr
mount -t 9p -o trans=virtio,version=9p2000.L,ro,cache=loose,msize=1048576 project /project
mount -t tmpfs tmp /tmp
mount -t tmpfs run /run
mount -t tmpfs shm /dev/shm
ln -s /proc/self/fd /dev/fd
ip link set lo up
mkdir -p /run/user/0
export XDG_RUNTIME_DIR=/run/user/0
chmod 700 /run/user/0
dbus-uuidgen >/etc/machine-id
ldconfig 2>/dev/null
cd /project
bash /command
echo "=== $?"
sync
echo o >/proc/sysrq-trigger
sleep 5
END
chmod +x "$root/init"
(cd "$root" && find . | cpio -o -H newc --quiet) >"$work/start"

share() { echo "-virtfs local,path=$1,mount_tag=$2,security_model=none,readonly=on,multidevs=remap"; }
# shellcheck disable=SC2046
timeout "${LIMIT:-90}" qemu-system-x86_64 -enable-kvm -cpu host -smp 4 -m 1500 -nographic -nic none -no-reboot \
    -kernel "$image" -initrd "$work/start" -append "console=ttyS0 quiet loglevel=3 panic=-1 rdinit=/init" \
    $(share /usr usr) $(share "$project" project) </dev/null | tr -d '\r' | tee "$work/out"
grep -q '^=== 0$' "$work/out"
