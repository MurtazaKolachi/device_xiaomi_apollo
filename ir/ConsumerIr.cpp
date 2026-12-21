/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

#define LOG_TAG "android.hardware.ir-service.xiaomi"

#include "ConsumerIr.h"

#include <android-base/logging.h>
#include <android-base/unique_fd.h>
#include <fcntl.h>
#include <linux/lirc.h>
#include <sys/ioctl.h>
#include <unistd.h>

namespace aidl {
namespace android {
namespace hardware {
namespace ir {

static const std::vector<ConsumerIrFreqRange> kCarrierFreqs = {
    {.minHz = 30000, .maxHz = 30000}, {.minHz = 33000, .maxHz = 33000},
    {.minHz = 36000, .maxHz = 36000}, {.minHz = 38000, .maxHz = 38000},
    {.minHz = 40000, .maxHz = 40000}, {.minHz = 56000, .maxHz = 56000},
};

::ndk::ScopedAStatus ConsumerIr::getCarrierFreqs(std::vector<ConsumerIrFreqRange>* _aidl_return) {
    *_aidl_return = kCarrierFreqs;
    return ::ndk::ScopedAStatus::ok();
}

::ndk::ScopedAStatus ConsumerIr::transmit(int32_t in_carrierFreqHz,
                                          const std::vector<int32_t>& in_pattern) {
    ::android::base::unique_fd fd(open("/dev/lirc0", O_RDWR));
    if (fd.get() < 0) {
        PLOG(ERROR) << "Failed to open /dev/lirc0";
        return ::ndk::ScopedAStatus::fromExceptionCode(EX_UNSUPPORTED_OPERATION);
    }

    uint32_t mode = LIRC_MODE_PULSE;
    if (ioctl(fd.get(), LIRC_SET_SEND_MODE, &mode) < 0) {
        PLOG(ERROR) << "Failed to set LIRC send mode";
        return ::ndk::ScopedAStatus::fromExceptionCode(EX_UNSUPPORTED_OPERATION);
    }

    uint32_t dutyCycle = 33;
    if (ioctl(fd.get(), LIRC_SET_SEND_DUTY_CYCLE, &dutyCycle) < 0) {
        PLOG(WARNING) << "Failed to set LIRC duty cycle";
    }

    uint32_t freq = static_cast<uint32_t>(in_carrierFreqHz);
    if (ioctl(fd.get(), LIRC_SET_SEND_CARRIER, &freq) < 0) {
        PLOG(ERROR) << "Failed to set LIRC carrier frequency: " << freq;
        return ::ndk::ScopedAStatus::fromExceptionCode(EX_ILLEGAL_ARGUMENT);
    }

    // LIRC expects an odd number of pulse/space values.
    size_t count = in_pattern.size();
    if (count == 0) {
        return ::ndk::ScopedAStatus::ok();
    }
    if ((count & 1) == 0) {
        count--;
    }

    ssize_t bytes = static_cast<ssize_t>(count * sizeof(int32_t));
    ssize_t written = write(fd.get(), in_pattern.data(), bytes);
    if (written != bytes) {
        PLOG(ERROR) << "Failed to write IR pattern to /dev/lirc0";
        return ::ndk::ScopedAStatus::fromServiceSpecificError(errno);
    }

    return ::ndk::ScopedAStatus::ok();
}

}  // namespace ir
}  // namespace hardware
}  // namespace android
}  // namespace aidl
