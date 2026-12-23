#
# Copyright (C) 2012 The CyanogenMod Project
#
# Licensed under the Apache License, Version 2.0 (the "License");
# you may not use this file except in compliance with the License.
# You may obtain a copy of the License at
#
#      http://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing, software
# distributed under the License is distributed on an "AS IS" BASIS,
# WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
# See the License for the specific language governing permissions and
# limitations under the License.
#

LOCAL_PATH := $(call my-dir)
include $(CLEAR_VARS)

LOCAL_SRC_FILES := $(call all-java-files-under, src)
LOCAL_SRC_FILES += $(call all-java-files-under, themes/src)
LOCAL_SRC_FILES += $(call all-java-files-under, libs/android-syntax-highlight/src)
LOCAL_SRC_FILES += $(call all-java-files-under, libs/color-picker-view/src)

LOCAL_STATIC_JAVA_LIBRARIES := libtruezip
# SMB (network shares): smbj and what it needs (libs/smbj/README.md)
LOCAL_STATIC_JAVA_LIBRARIES += \
    cmfm-smbj \
    cmfm-asn-one \
    cmfm-mbassador \
    cmfm-commons-net \
    cmfm-jsch \
    apache-commons-compress \
    bouncycastle-unbundled \
    slf4j-jdk14

LOCAL_RESOURCE_DIR := $(addprefix $(LOCAL_PATH)/, themes/res res)
LOCAL_AAPT_INCLUDE_ALL_RESOURCES := true
LOCAL_AAPT_FLAGS := --auto-add-overlay

LOCAL_PRIVATE_PLATFORM_APIS := true
LOCAL_PACKAGE_NAME := CMFileManager
LOCAL_CERTIFICATE := platform
LOCAL_PROGUARD_FLAG_FILES := proguard.flags
LOCAL_REQUIRED_MODULES := default-permissions-CMFileManager.xml

include $(BUILD_PACKAGE)


include $(CLEAR_VARS)
LOCAL_MODULE := default-permissions-CMFileManager.xml
LOCAL_MODULE_CLASS := ETC
LOCAL_MODULE_PATH := $(TARGET_OUT_ETC)/default-permissions
LOCAL_SRC_FILES := etc/$(LOCAL_MODULE)
include $(BUILD_PREBUILT)

include $(CLEAR_VARS)
LOCAL_PREBUILT_STATIC_JAVA_LIBRARIES := \
    cmfm-smbj:libs/smbj/smbj-0.11.5.jar \
    cmfm-asn-one:libs/smbj/asn-one-0.6.0.jar \
    cmfm-mbassador:libs/smbj/mbassador-1.3.0.jar \
    cmfm-commons-net:libs/commons-net/commons-net-3.13.0.jar \
    cmfm-jsch:libs/jsch/jsch-2.28.9.jar
include $(BUILD_MULTI_PREBUILT)
