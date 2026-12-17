# Copyright 2026 Felix Knauff
# SPDX-License-Identifier: Apache-2.0
#
# S5-21: LAME (LGPL-2.0-or-later) as its own shared library, libmp3lame.so, built from the unmodified 3.100
# sources in lame/, so it can be replaced (LGPL section 6). Our JNI shim, libsemamp3.so, links to it dynamically.
LOCAL_PATH := $(call my-dir)

include $(CLEAR_VARS)
LOCAL_MODULE := mp3lame
LOCAL_SRC_FILES := $(patsubst $(LOCAL_PATH)/%,%,$(wildcard $(LOCAL_PATH)/lame/libmp3lame/*.c))
LOCAL_C_INCLUDES := $(LOCAL_PATH)/config $(LOCAL_PATH)/lame/include $(LOCAL_PATH)/lame/libmp3lame
LOCAL_EXPORT_C_INCLUDES := $(LOCAL_PATH)/lame/include
# LAME's own code: its warnings are not ours to fix.
LOCAL_CFLAGS := -DHAVE_CONFIG_H -O2 -w
LOCAL_LDLIBS := -lm
include $(BUILD_SHARED_LIBRARY)

include $(CLEAR_VARS)
LOCAL_MODULE := semamp3
LOCAL_SRC_FILES := semamp3_jni.c
LOCAL_CFLAGS := -O2 -Wall -Werror
LOCAL_SHARED_LIBRARIES := mp3lame
include $(BUILD_SHARED_LIBRARY)
