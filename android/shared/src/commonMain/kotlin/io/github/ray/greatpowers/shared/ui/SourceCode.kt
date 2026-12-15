package io.github.ray.greatpowers.shared.ui

/**
 * Public source-code repository of the app, shown and linked on Authors & Licenses (GPL-3.0 §6).
 * The public repository since 2026-12-11; keep this the only definition (AppIdentityTest checks the copies).
 */
const val SOURCE_URL = "https://github.com/vivogf/waltz-of-empires"

/** The privacy policy (PRIVACY.md on the default branch), linked on Authors & Licenses; the same address goes into Play Console. */
const val PRIVACY_URL = "$SOURCE_URL/blob/HEAD/PRIVACY.md"

/**
 * The public contact address (owner's choice, 2026-12-15), shown and linked on Authors & Licenses. The same
 * address is in PRIVACY.md, SECURITY.md, the READMEs, the store texts, the F-Droid recipe and Play Console;
 * keep this the only definition in code (AppIdentityTest checks the copies).
 */
const val CONTACT_EMAIL = "waltz_of_empires@proton.me"

/** Compose resource holding the unmodified OFL.txt of the bundled EB Garamond fonts. */
const val EB_GARAMOND_OFL_PATH = "files/licenses/ebgaramond-OFL.txt"

/** Compose resource holding the GNU GPL v3 text: the repository's LICENSE, unmodified. */
const val GPL_PATH = "files/licenses/gpl-3.0.txt"

/** Compose resource holding the GNU AGPL v3 text: the repository's LICENSES/AGPL-3.0-or-later.txt, unmodified. */
const val AGPL_PATH = "files/licenses/agpl-3.0.txt"

/** Compose resource holding the Go LICENSE (BSD-3-Clause), which covers the Go runtime and golang.org/x/mobile. */
const val GO_LICENSE_PATH = "files/licenses/go-LICENSE.txt"
