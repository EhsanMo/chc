// Modified copy for the CHC pattern benchmark: Javadoc comments removed and members trimmed (see case.json "trimming").
/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License.  You may obtain a copy of the License at
 *
 *      https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.apache.commons.lang3.text;

import java.io.IOException;
import java.io.Reader;
import java.io.Serializable;
import java.io.Writer;
import java.nio.CharBuffer;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;

import org.apache.commons.lang3.ArrayFill;
import org.apache.commons.lang3.ArrayUtils;
import org.apache.commons.lang3.ObjectUtils;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.Strings;
import org.apache.commons.lang3.builder.Builder;
    // [trimmed: upstream lines 35-84]
@Deprecated
public class StrBuilder implements CharSequence, Appendable, Serializable, Builder<String> {
    // [trimmed: upstream lines 87-181]
    final class StrBuilderTokenizer extends StrTokenizer {

        StrBuilderTokenizer() {
        }

        @Override
        public String getContent() {
            final String str = super.getContent();
            if (str == null) {
                return StrBuilder.this.toString();
            }
            return str;
        }

        @Override
        protected List<String> tokenize(final char[] chars, final int offset, final int count) {
            if (chars == null) {
                return super.tokenize(StrBuilder.this.buffer, 0, StrBuilder.this.size());
            }
            return super.tokenize(chars, offset, count);
        }
    }
    // [trimmed: upstream lines 209-276]
    protected char[] buffer; // TODO make private?

    protected int size; // TODO make private?
    // [trimmed: upstream lines 281-1535]
    public StrTokenizer asTokenizer() {
        return new StrBuilderTokenizer();
    }
    // [trimmed: upstream lines 1539-2881]
    public int size() {
        return size;
    }
    // [trimmed: upstream lines 2885-2999]
    @Override
    public String toString() {
        return new String(buffer, 0, size);
    }
}
