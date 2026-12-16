#!/vendor/bin/sh
#
# Copyright (C) 2026 The LineageOS Project
#
# SPDX-License-Identifier: Apache-2.0
#

ZRAM_DEV="/dev/block/zram0"
ZRAM_SYS="/sys/block/zram0"

[ -r "$ZRAM_SYS/disksize" ] || exit 0

read_mem_total() {
    MemTotal=
    while read -r key value unit; do
        if [ "$key" = "MemTotal:" ]; then
            MemTotal=$value
            break
        fi
    done < /proc/meminfo
    case "$MemTotal" in
        ''|*[!0-9]*) return 1 ;;
    esac
    [ "$MemTotal" -gt 0 ]
}

default_zram_size_mb() {
    read_mem_total || return 1
    RamSizeGB=$((MemTotal / 1048576 + 1))
    if [ "$RamSizeGB" -le 2 ]; then
        zRamSizeMB=$((RamSizeGB * 1024 * 3 / 4))
    else
        zRamSizeMB=$((RamSizeGB * 1024 / 2))
    fi
    [ "$zRamSizeMB" -le 4096 ] || zRamSizeMB=4096
    echo "$zRamSizeMB"
}

is_zram_active() {
    while read -r filename rest; do
        if [ "$filename" = "$ZRAM_DEV" ]; then
            return 0
        fi
    done < /proc/swaps
    return 1
}

current_comp_algo() {
    [ -r "$ZRAM_SYS/comp_algorithm" ] || return
    for token in $(cat "$ZRAM_SYS/comp_algorithm"); do
        case "$token" in
            \[*\])
                token=${token#\[}
                token=${token%\]}
                echo "$token"
                return
                ;;
        esac
    done
}

# 1. Apply swappiness (valid range 0..100, default 60).
swappiness=$(getprop persist.sys.xiaomi.zram.swappiness)
case "$swappiness" in
    ''|*[!0-9]*) swappiness=60 ;;
esac
[ "$swappiness" -gt 100 ] && swappiness=100
if [ -w /proc/sys/vm/swappiness ]; then
    echo "$swappiness" > /proc/sys/vm/swappiness
fi

# 2. Determine target ZRAM size in MiB (0 = disabled; unset = device default).
size_mb=$(getprop persist.sys.xiaomi.zram.size)
case "$size_mb" in
    ''|*[!0-9]*)
        size_mb=$(default_zram_size_mb) || exit 1
        ;;
esac
[ "$size_mb" -gt 8192 ] && size_mb=8192

# 3. Determine target compression algorithm (default lz4).
comp=$(getprop persist.sys.xiaomi.zram.comp)
case "$comp" in
    lz4|zstd) ;;
    *) comp="lz4" ;;
esac

# 4. Compare against current state using 512-byte sectors (avoids 32-bit mksh overflow).
cur_sectors=$(cat "$ZRAM_SYS/size" 2>/dev/null)
case "$cur_sectors" in
    ''|*[!0-9]*) cur_sectors=0 ;;
esac
cur_mb=$((cur_sectors / 2048))
cur_comp=$(current_comp_algo)
if is_zram_active; then
    active=1
else
    active=0
fi

if [ "$size_mb" -eq 0 ]; then
    if [ "$active" -eq 0 ] && [ "$cur_sectors" -eq 0 ]; then
        exit 0
    fi
else
    if [ "$active" -eq 1 ] && [ "$cur_mb" -eq "$size_mb" ] && [ "$cur_comp" = "$comp" ]; then
        exit 0
    fi
fi

# 5. Deactivate existing swap before reconfiguring.
# If swapoff fails (e.g., ENOMEM under heavy pressure), keep the current ZRAM intact.
if [ "$active" -eq 1 ]; then
    swapoff "$ZRAM_DEV" || exit 1
fi

initstate=$(cat "$ZRAM_SYS/initstate" 2>/dev/null)
if [ "$cur_sectors" -ne 0 ] || [ "$initstate" = "1" ]; then
    echo 1 > "$ZRAM_SYS/reset" || exit 1
fi

# If user disabled ZRAM, we are done.
if [ "$size_mb" -eq 0 ]; then
    exit 0
fi

# 6. Configure and activate ZRAM.
if ! echo "$comp" > "$ZRAM_SYS/comp_algorithm" 2>/dev/null; then
    echo lz4 > "$ZRAM_SYS/comp_algorithm" || exit 1
fi

if [ -f "$ZRAM_SYS/use_dedup" ]; then
    echo 1 > "$ZRAM_SYS/use_dedup"
fi

echo "${size_mb}M" > "$ZRAM_SYS/disksize" || exit 1

for slab in zs_handle zspage; do
    if [ -e "/sys/kernel/slab/$slab/store_user" ]; then
        echo 0 > "/sys/kernel/slab/$slab/store_user"
    fi
done

mkswap "$ZRAM_DEV" || exit 1
swapon "$ZRAM_DEV" -p 32758
