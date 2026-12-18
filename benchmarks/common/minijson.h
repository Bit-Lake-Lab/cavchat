// minijson.h: the little JSON both benchmark harnesses need, without a library.
// Not a parser: it finds a key's first value in a document and copies it out.
// Good for the flat, known documents the runtimes return and our prompt files.
#ifndef IAG_MINIJSON_H
#define IAG_MINIJSON_H

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

// Writes `s` as a JSON string.
static inline void mj_str(FILE* o, const char* s) {
  fputc('"', o);
  for (const unsigned char* p = (const unsigned char*)(s ? s : ""); *p; p++) {
    switch (*p) {
      case '"': fputs("\\\"", o); break;
      case '\\': fputs("\\\\", o); break;
      case '\n': fputs("\\n", o); break;
      case '\r': fputs("\\r", o); break;
      case '\t': fputs("\\t", o); break;
      default:
        if (*p < 0x20) fprintf(o, "\\u%04x", *p);
        else fputc(*p, o);
    }
  }
  fputc('"', o);
}

// Writes a number, or null for NaN.
static inline void mj_num(FILE* o, double v) {
  if (v != v) fputs("null", o);
  else fprintf(o, "%.6f", v);
}

// Position just after `"key":` (and spaces), at or after `from`; NULL if absent.
static inline const char* mj_find(const char* json, const char* key) {
  char pat[96];
  snprintf(pat, sizeof pat, "\"%s\"", key);
  size_t plen = strlen(pat);
  for (const char* p = json; p && (p = strstr(p, pat)) != NULL; p += plen) {
    const char* q = p + plen;
    while (*q == ' ' || *q == '\n' || *q == '\r' || *q == '\t') q++;
    if (*q != ':') continue;
    q++;
    while (*q == ' ' || *q == '\n' || *q == '\r' || *q == '\t') q++;
    return q;
  }
  return NULL;
}

// Unescapes the JSON string starting at `p` (on its opening quote) into dst.
static inline size_t mj_unescape(const char* p, char* dst, size_t cap, size_t n) {
  if (*p != '"') return n;
  p++;
  while (*p && *p != '"') {
    char c = *p++;
    if (c == '\\' && *p) {
      char e = *p++;
      switch (e) {
        case 'n': c = '\n'; break;
        case 't': c = '\t'; break;
        case 'r': c = '\r'; break;
        case 'b': c = '\b'; break;
        case 'f': c = '\f'; break;
        case 'u': {
          unsigned v = 0;
          for (int i = 0; i < 4 && *p; i++, p++) {
            char h = *p;
            v = v * 16 + (unsigned)(h >= 'a' ? h - 'a' + 10 : h >= 'A' ? h - 'A' + 10 : h - '0');
          }
          if (v >= 0xD800 && v <= 0xDBFF && p[0] == '\\' && p[1] == 'u') {  // surrogate pair
            unsigned lo = 0;
            const char* q = p + 2;
            for (int i = 0; i < 4 && *q; i++, q++) {
              char h = *q;
              lo = lo * 16 + (unsigned)(h >= 'a' ? h - 'a' + 10 : h >= 'A' ? h - 'A' + 10 : h - '0');
            }
            if (lo >= 0xDC00 && lo <= 0xDFFF) { v = 0x10000 + ((v - 0xD800) << 10) + (lo - 0xDC00); p = q; }
          }
          if (v < 0x80) { if (n + 1 < cap) dst[n++] = (char)v; }
          else if (v < 0x800) { if (n + 2 < cap) { dst[n++] = (char)(0xC0 | (v >> 6)); dst[n++] = (char)(0x80 | (v & 0x3F)); } }
          else if (v < 0x10000) { if (n + 3 < cap) { dst[n++] = (char)(0xE0 | (v >> 12)); dst[n++] = (char)(0x80 | ((v >> 6) & 0x3F)); dst[n++] = (char)(0x80 | (v & 0x3F)); } }
          else if (n + 4 < cap) { dst[n++] = (char)(0xF0 | (v >> 18)); dst[n++] = (char)(0x80 | ((v >> 12) & 0x3F)); dst[n++] = (char)(0x80 | ((v >> 6) & 0x3F)); dst[n++] = (char)(0x80 | (v & 0x3F)); }
          continue;
        }
        default: c = e;
      }
    }
    if (n + 1 < cap) dst[n++] = c;
  }
  dst[n] = 0;
  return n;
}

// Appends the unescaped value of every string field `key` into dst.
static inline size_t mj_strings(const char* json, const char* key, char* dst, size_t cap) {
  size_t n = 0;
  dst[0] = 0;
  char pat[96];
  snprintf(pat, sizeof pat, "\"%s\"", key);
  size_t plen = strlen(pat);
  for (const char* p = json; (p = strstr(p, pat)) != NULL; p += plen) {
    const char* q = p + plen;
    while (*q == ' ') q++;
    if (*q != ':') continue;
    q++;
    while (*q == ' ') q++;
    if (*q == '"') n = mj_unescape(q, dst, cap, n);
  }
  return n;
}

// The first string value of `key`, unescaped and malloc'ed ("" when absent).
static inline char* mj_string(const char* json, const char* key) {
  const char* p = json ? mj_find(json, key) : NULL;
  size_t cap = p ? strlen(p) + 1 : 1;
  char* out = (char*)calloc(cap, 1);
  if (p && *p == '"') mj_unescape(p, out, cap, 0);
  return out;
}

// The first numeric value of `key`; NaN when absent or not a number.
static inline double mj_number(const char* json, const char* key) {
  const char* p = json ? mj_find(json, key) : NULL;
  if (!p || !(*p == '-' || (*p >= '0' && *p <= '9'))) return 0.0 / 0.0;
  return strtod(p, NULL);
}

// The raw JSON value of the first `key` (object, array, string or scalar), malloc'ed;
// NULL when absent.
static inline char* mj_raw(const char* json, const char* key) {
  const char* p = json ? mj_find(json, key) : NULL;
  if (!p) return NULL;
  const char* q = p;
  if (*q == '{' || *q == '[') {
    int depth = 0;
    int in_str = 0;
    for (; *q; q++) {
      if (in_str) {
        if (*q == '\\' && q[1]) q++;
        else if (*q == '"') in_str = 0;
        continue;
      }
      if (*q == '"') in_str = 1;
      else if (*q == '{' || *q == '[') depth++;
      else if (*q == '}' || *q == ']') { if (--depth == 0) { q++; break; } }
    }
  } else if (*q == '"') {
    for (q++; *q && *q != '"'; q++)
      if (*q == '\\' && q[1]) q++;
    if (*q) q++;
  } else {
    while (*q && *q != ',' && *q != '}' && *q != ']' && *q != '\n') q++;
  }
  size_t n = (size_t)(q - p);
  char* out = (char*)malloc(n + 1);
  memcpy(out, p, n);
  out[n] = 0;
  return out;
}

static inline char* mj_read_file(const char* path) {
  FILE* f = fopen(path, "rb");
  if (!f) return NULL;
  fseek(f, 0, SEEK_END);
  long n = ftell(f);
  fseek(f, 0, SEEK_SET);
  char* buf = (char*)malloc((size_t)n + 1);
  size_t got = fread(buf, 1, (size_t)n, f);
  buf[got] = 0;
  fclose(f);
  if (got > 0 && buf[got - 1] == '\n') buf[got - 1] = 0;  // the text as written
  return buf;
}

// Writes `n` bytes as base64.
static inline void mj_base64(FILE* o, const unsigned char* b, size_t n) {
  static const char t[] = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
  size_t i = 0;
  for (; i + 2 < n; i += 3) {
    unsigned v = (unsigned)b[i] << 16 | (unsigned)b[i + 1] << 8 | b[i + 2];
    fputc(t[v >> 18], o); fputc(t[(v >> 12) & 63], o); fputc(t[(v >> 6) & 63], o); fputc(t[v & 63], o);
  }
  if (i < n) {
    unsigned v = (unsigned)b[i] << 16 | (i + 1 < n ? (unsigned)b[i + 1] << 8 : 0);
    fputc(t[v >> 18], o); fputc(t[(v >> 12) & 63], o);
    fputc(i + 1 < n ? t[(v >> 6) & 63] : '=', o);
    fputc('=', o);
  }
}

// A whole file's bytes, malloc'ed; *n receives the length. NULL if unreadable.
static inline unsigned char* mj_read_bytes(const char* path, size_t* n) {
  FILE* f = fopen(path, "rb");
  if (!f) return NULL;
  fseek(f, 0, SEEK_END);
  long len = ftell(f);
  fseek(f, 0, SEEK_SET);
  unsigned char* buf = (unsigned char*)malloc(len > 0 ? (size_t)len : 1);
  *n = fread(buf, 1, (size_t)(len > 0 ? len : 0), f);
  fclose(f);
  return buf;
}

// `rel` resolved against the directory of `file` (unless it is absolute), malloc'ed.
static inline char* mj_beside(const char* file, const char* rel) {
  if (rel[0] == '/') return strdup(rel);
  const char* slash = strrchr(file, '/');
  size_t d = slash ? (size_t)(slash - file + 1) : 0;
  char* out = (char*)malloc(d + strlen(rel) + 1);
  memcpy(out, file, d);
  strcpy(out + d, rel);
  return out;
}

#endif
