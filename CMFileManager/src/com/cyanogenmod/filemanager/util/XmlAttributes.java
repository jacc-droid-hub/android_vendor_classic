/*
 * Copyright (C) 2026 The LineageOS Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.cyanogenmod.filemanager.util;

import android.content.res.XmlResourceParser;

/**
 * Reads the attributes of an XML element by name. R.styleable indexes aren't
 * attribute positions (aapt2 sorts them by name, aapt kept declaration order).
 */
public final class XmlAttributes {

    private XmlAttributes() {
    }

    private static int indexOf(XmlResourceParser parser, String name) {
        int count = parser.getAttributeCount();
        for (int i = 0; i < count; i++) {
            if (name.equals(parser.getAttributeName(i))) {
                return i;
            }
        }
        return -1;
    }

    /**
     * @return The attribute's value, or null if the element doesn't have it
     */
    public static String getValue(XmlResourceParser parser, String name) {
        int i = indexOf(parser, name);
        return i < 0 ? null : parser.getAttributeValue(i);
    }

    /**
     * @return The attribute's resource id, or defaultValue if it isn't a resource
     */
    public static int getResourceValue(XmlResourceParser parser, String name, int defaultValue) {
        int i = indexOf(parser, name);
        return i < 0 ? defaultValue : parser.getAttributeResourceValue(i, defaultValue);
    }
}
