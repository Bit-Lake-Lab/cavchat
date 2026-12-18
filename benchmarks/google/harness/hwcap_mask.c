// LD_PRELOAD shim for the Android emulator on Apple Silicon (M4/M5).
//
// The emulator's guest kernel (Android 15, Linux 6.6) reports SVE2 and SME hwcaps
// because the host CPU implements SME, but the host has no non-streaming SVE, so any
// SVE instruction outside streaming mode raises SIGILL. Linux fixed this in 6.14
// ("arm64: Filter out SVE hwcaps when FEAT_SVE isn't implemented"); the emulator's
// kernel predates the fix. LiteRT-LM's CPU kernels trust the hwcaps and crash.
//
// This shim does what the fixed kernel does: it hides the SVE/SVE2 hwcaps from
// getauxval() (and the SME ones too with IAG_HWCAP_MASK=sve+sme), so the CPU kernels
// fall back to NEON. Real phones are not affected, and nothing else is changed.
#include <dlfcn.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <sys/auxv.h>

#ifndef AT_HWCAP2
#define AT_HWCAP2 26
#endif

// AT_HWCAP: SVE is bit 22.
#define SVE_HWCAP (1UL << 22)
// AT_HWCAP2: SVE2 and its extensions (the bits the Linux 6.14 fix filters).
#define SVE_HWCAP2                                                                     \
  ((1UL << 1) | (1UL << 2) | (1UL << 3) | (1UL << 4) | (1UL << 5) | (1UL << 6) |      \
   (1UL << 9) | (1UL << 10) | (1UL << 11) | (1UL << 12) | (1UL << 33) | (1UL << 36) | \
   (1UL << 45))
// AT_HWCAP2: SME and its extensions (masked only with IAG_HWCAP_MASK=sve+sme).
#define SME_HWCAP2                                                                     \
  ((1UL << 23) | (1UL << 24) | (1UL << 25) | (1UL << 26) | (1UL << 27) |               \
   (1UL << 28) | (1UL << 29) | (1UL << 30) | (1UL << 37) | (1UL << 38) |               \
   (1UL << 39) | (1UL << 40) | (1UL << 41) | (1UL << 42) | (1UL << 57) |               \
   (1UL << 58) | (1UL << 59) | (1UL << 60) | (1UL << 61) | (1UL << 62))

unsigned long getauxval(unsigned long type) {
  static unsigned long (*real)(unsigned long) = 0;
  static int mask_sme = -1;
  if (!real) real = (unsigned long (*)(unsigned long))dlsym(RTLD_NEXT, "getauxval");
  if (mask_sme < 0) {
    const char* m = getenv("IAG_HWCAP_MASK");
    mask_sme = (m && strstr(m, "sme")) ? 1 : 0;
  }
  unsigned long v = real ? real(type) : 0;
  if (type == AT_HWCAP) v &= ~SVE_HWCAP;
  if (type == AT_HWCAP2) v &= ~(SVE_HWCAP2 | (mask_sme ? SME_HWCAP2 : 0));
  return v;
}
