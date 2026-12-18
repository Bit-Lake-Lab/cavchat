// Memory of the current process, split the same way on both sides, and a background
// sampler that keeps the peaks.
//
// Both runtimes now map model weights from files, so "resident" mixes two things: pages
// the process owns (anonymous: heap, copies, caches; what iOS counts against an app) and
// pages of mapped files (clean, file-backed: the OS can drop and re-read them). So each
// sample has:
//
//   field        Linux / Android (/proc/self/status)   Apple (task_vm_info)
//   resident     VmRSS                                 resident_size
//   anon         RssAnon + RssShmem                    internal (+ compressed)
//   file         RssFile                               external
//   footprint    -1                                    phys_footprint
//
// Apple's peaks also come from the kernel's own peak counters (resident_size_peak,
// internal_peak, external_peak, ledger_phys_footprint_peak), which see spikes between
// two samples; Linux has VmHWM for the resident peak only, so its anon and file peaks
// are the sampler's (every 20 ms).
#ifndef BENCH_MEMSAMPLE_H
#define BENCH_MEMSAMPLE_H

#include <pthread.h>
#include <stdio.h>
#include <string.h>
#include <time.h>

#if defined(__APPLE__)
#include <mach/mach.h>
#endif

typedef struct {
  long long resident, anon, file, footprint;
} MemSample;

typedef struct {
  MemSample peak;
  long long kernel_peak_resident;   // VmHWM / resident_size_peak
  long long kernel_peak_footprint;  // Apple: ledger_phys_footprint_peak
  long long kernel_peak_anon;       // Apple: internal_peak
  long long kernel_peak_file;       // Apple: external_peak
  int samples;
} MemPeaks;

static inline MemSample mem_sample(MemPeaks* kernel) {
  MemSample s = {-1, -1, -1, -1};
#if defined(__APPLE__)
  task_vm_info_data_t vm;
  mach_msg_type_number_t count = TASK_VM_INFO_COUNT;
  if (task_info(mach_task_self(), TASK_VM_INFO, (task_info_t)&vm, &count) == KERN_SUCCESS) {
    s.resident = (long long)vm.resident_size;
    s.anon = (long long)vm.internal + (long long)vm.compressed;
    s.file = (long long)vm.external;
    s.footprint = (long long)vm.phys_footprint;
    if (kernel) {
      kernel->kernel_peak_resident = (long long)vm.resident_size_peak;
      kernel->kernel_peak_anon = (long long)vm.internal_peak;
      kernel->kernel_peak_file = (long long)vm.external_peak;
      if (count >= TASK_VM_INFO_REV3_COUNT) kernel->kernel_peak_footprint = (long long)vm.ledger_phys_footprint_peak;
    }
  }
#else
  FILE* f = fopen("/proc/self/status", "r");
  if (f) {
    char line[256];
    long long anon = -1, shmem = 0;
    while (fgets(line, sizeof line, f)) {
      long long kb;
      if (sscanf(line, "VmRSS: %lld kB", &kb) == 1) s.resident = kb * 1024;
      else if (sscanf(line, "RssAnon: %lld kB", &kb) == 1) anon = kb * 1024;
      else if (sscanf(line, "RssFile: %lld kB", &kb) == 1) s.file = kb * 1024;
      else if (sscanf(line, "RssShmem: %lld kB", &kb) == 1) shmem = kb * 1024;
      else if (kernel && sscanf(line, "VmHWM: %lld kB", &kb) == 1) kernel->kernel_peak_resident = kb * 1024;
    }
    if (anon >= 0) s.anon = anon + shmem;
    fclose(f);
  }
#endif
  return s;
}

static inline void mem_fold(MemPeaks* p, MemSample s) {
  if (s.resident > p->peak.resident) p->peak.resident = s.resident;
  if (s.anon > p->peak.anon) p->peak.anon = s.anon;
  if (s.file > p->peak.file) p->peak.file = s.file;
  if (s.footprint > p->peak.footprint) p->peak.footprint = s.footprint;
  p->samples++;
}

typedef struct {
  pthread_t thread;
  pthread_mutex_t mu;
  MemPeaks peaks;
  volatile int stop;
} MemSampler;

static void* mem_sampler_loop(void* arg) {
  MemSampler* m = (MemSampler*)arg;
  struct timespec ts = {0, 20 * 1000 * 1000};
  while (!m->stop) {
    MemSample s = mem_sample(NULL);
    pthread_mutex_lock(&m->mu);
    mem_fold(&m->peaks, s);
    pthread_mutex_unlock(&m->mu);
    nanosleep(&ts, NULL);
  }
  return NULL;
}

static inline void mem_sampler_start(MemSampler* m) {
  memset(m, 0, sizeof *m);
  m->peaks.peak = (MemSample){-1, -1, -1, -1};
  m->peaks.kernel_peak_resident = m->peaks.kernel_peak_footprint = -1;
  m->peaks.kernel_peak_anon = m->peaks.kernel_peak_file = -1;
  pthread_mutex_init(&m->mu, NULL);
  pthread_create(&m->thread, NULL, mem_sampler_loop, m);
}

// Stops the sampler and returns the peaks, the kernel's counters read last.
static inline MemPeaks mem_sampler_stop(MemSampler* m) {
  m->stop = 1;
  pthread_join(m->thread, NULL);
  MemPeaks p = m->peaks;
  mem_fold(&p, mem_sample(&p));
  pthread_mutex_destroy(&m->mu);
  return p;
}

static inline void mem_json_sample(FILE* o, const char* key, MemSample s) {
  fprintf(o, "\"%s\": {\"resident\": %lld, \"anon\": %lld, \"file\": %lld, \"footprint\": %lld}", key, s.resident,
          s.anon, s.file, s.footprint);
}

// "memory_split": {"after_load": {...}, "at_end": {...}, "peak": {...}, "kernel_peak": {...}}
static inline void mem_json(FILE* o, MemSample after_load, MemSample at_end, MemPeaks p) {
  fputs("  \"memory_split\": {", o);
  mem_json_sample(o, "after_load", after_load);
  fputs(", ", o);
  mem_json_sample(o, "at_end", at_end);
  fputs(", ", o);
  mem_json_sample(o, "peak", p.peak);
  fprintf(o, ", \"kernel_peak\": {\"resident\": %lld, \"anon\": %lld, \"file\": %lld, \"footprint\": %lld}, \"samples\": %d},\n",
          p.kernel_peak_resident, p.kernel_peak_anon, p.kernel_peak_file, p.kernel_peak_footprint, p.samples);
}

#endif
