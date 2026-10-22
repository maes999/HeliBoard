/*
 * Copyright (C) 2012 The Android Open Source Project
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

#include "suggest/core/layout/additional_proximity_chars.h"

namespace latinime {
// TODO: Stop using hardcoded additional proximity characters.
// TODO: Have proximity character informations in each language's binary dictionary.
const int AdditionalProximityChars::LOCALE_EN_US[LOCALE_EN_US_SIZE] = { 'e', 'n' };

const int AdditionalProximityChars::EN_US_ADDITIONAL_A[EN_US_ADDITIONAL_A_SIZE] = {
    'e', 'i', 'o', 'u'
};

const int AdditionalProximityChars::EN_US_ADDITIONAL_E[EN_US_ADDITIONAL_E_SIZE] = {
    'a', 'i', 'o', 'u'
};

const int AdditionalProximityChars::EN_US_ADDITIONAL_I[EN_US_ADDITIONAL_I_SIZE] = {
    'a', 'e', 'o', 'u'
};

const int AdditionalProximityChars::EN_US_ADDITIONAL_O[EN_US_ADDITIONAL_O_SIZE] = {
    'a', 'e', 'i', 'u'
};

const int AdditionalProximityChars::EN_US_ADDITIONAL_U[EN_US_ADDITIONAL_U_SIZE] = {
    'a', 'e', 'i', 'o'
};
const AdditionalProximityChars::AdditionalChar
        AdditionalProximityChars::THAI_ADDITIONAL_CHARS[] = {
    { 0x0E20, 0x0E53 }, { 0x0E16, 0x0E54 }, { 0x0E38, 0x0E39 },
    { 0x0E36, 0x0E3F }, { 0x0E04, 0x0E55 }, { 0x0E15, 0x0E56 },
    { 0x0E08, 0x0E57 }, { 0x0E02, 0x0E58 }, { 0x0E0A, 0x0E59 },
    { 0x0E46, 0x0E50 }, { 0x0E33, 0x0E0E }, { 0x0E1E, 0x0E11 },
    { 0x0E30, 0x0E18 }, { 0x0E31, 0x0E4D }, { 0x0E35, 0x0E4A },
    { 0x0E23, 0x0E13 }, { 0x0E19, 0x0E2F }, { 0x0E22, 0x0E0D },
    { 0x0E1A, 0x0E10 }, { 0x0E1F, 0x0E24 }, { 0x0E2B, 0x0E06 },
    { 0x0E01, 0x0E0F }, { 0x0E14, 0x0E42 }, { 0x0E40, 0x0E0C },
    { 0x0E49, 0x0E47 }, { 0x0E48, 0x0E4B }, { 0x0E32, 0x0E29 },
    { 0x0E2A, 0x0E28 }, { 0x0E27, 0x0E0B }, { 0x0E03, 0x0E05 },
    { 0x0E41, 0x0E09 }, { 0x0E2D, 0x0E2E }, { 0x0E34, 0x0E3A },
    { 0x0E37, 0x0E4C }, { 0x0E21, 0x0E12 }, { 0x0E43, 0x0E2C },
    { 0x0E1D, 0x0E26 },
};
} // namespace latinime
