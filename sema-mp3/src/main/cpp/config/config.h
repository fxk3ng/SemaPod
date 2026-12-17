/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 *
 * Build configuration for the unmodified LAME 3.100 sources in ../lame (S5-21), in place of the config.h its
 * configure script would write. Only what Android's bionic libc offers; no SSE paths (ARM has none).
 */
#ifndef SEMAPOD_LAME_CONFIG_H
#define SEMAPOD_LAME_CONFIG_H

#define STDC_HEADERS 1
#define HAVE_STDINT_H 1
#define HAVE_INTTYPES_H 1
#define HAVE_LIMITS_H 1
#define HAVE_ERRNO_H 1
#define HAVE_FCNTL_H 1
#define HAVE_STRCHR 1
#define HAVE_MEMCPY 1
#define USE_FAST_LOG 1

/* What configure writes when the system has no such type. */
typedef float ieee754_float32_t;

#endif
