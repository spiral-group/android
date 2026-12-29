/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.impl

import io.element.android.libraries.matrix.api.spiral.posts.SpiralCatalogFact
import io.element.android.libraries.matrix.api.spiral.posts.SpiralCatalogItem
import io.element.android.libraries.matrix.api.spiral.posts.SpiralCatalogSection
import io.element.android.libraries.matrix.api.spiral.posts.SpiralCatalogStill

// P4's answers, copied from W9-post-artifact-vectors.json (SDK c5a8bf86b, sha256 d081818e…), case «today's catalogue, read in English»:
// twelve of its 51 items verbatim, and its shelves for an unknown count and for a room of two cut to those twelve (shelves left with none
// dropped). A presenter test hands these to the fake as the SDK's answers; nothing here is a rule.
// The catalogue's sections are unchanged in the vectors of SDK 05b75e4e1 (sha256 e67f80b4…).

val whoWheel = SpiralCatalogItem(
    id = "who-wheel",
    title = "Who's-it wheel",
    description = "A wheel of everyone's names that stops on the same one for all",
    ask = null,
    aspect = "1:1",
    runtime = "1.2",
    source = "who-wheel/app.jsx",
    module = "who-wheel/app.js",
    moduleSha256 = "ce93b3c555738e485d6bfbec0510cca30d172df517f587073b52dcc826c1cf04",
    manifest = "who-wheel/manifest.json",
    still = SpiralCatalogStill(
        path = "who-wheel/still.en.jpg",
        sha256 = "7a538bbf0467ee20ed3e663abab590c9965011e0ec23712c99f308c688521b4f",
        language = "en",
    ),
    facts = listOf(SpiralCatalogFact.PlayersGroup, SpiralCatalogFact.Names, SpiralCatalogFact.SameForAll),
    isNew = false,
)

val dice = SpiralCatalogItem(
    id = "dice",
    title = "Dice",
    description = "Roll a d6 and see who rolled what",
    ask = null,
    aspect = "1:1",
    runtime = "1.2",
    source = "dice/app.jsx",
    module = "dice/app.js",
    moduleSha256 = "914f2259748964d93e3a25a05a79f15ec9e7ac77bbffb9573af62b8b7a06735f",
    manifest = "dice/manifest.json",
    still = SpiralCatalogStill(
        path = "dice/still.en.jpg",
        sha256 = "83dc84cbf384bf9178a865380bda85617155c5e9b4f5db08b5306357747cec98",
        language = "en",
    ),
    facts = listOf(SpiralCatalogFact.PlayersGroup, SpiralCatalogFact.SameForAll, SpiralCatalogFact.Shown),
    isNew = false,
)

val ticTacToe = SpiralCatalogItem(
    id = "tic-tac-toe",
    title = "Tic-tac-toe",
    description = "The first two to touch the board play; the rest watch",
    ask = null,
    aspect = "1:1",
    runtime = "1.2",
    source = "tic-tac-toe/app.jsx",
    module = "tic-tac-toe/app.js",
    moduleSha256 = "801d4199cef323ebb62d052203cd5165b07281aebbd31f976e1bc93f04ba126b",
    manifest = "tic-tac-toe/manifest.json",
    still = SpiralCatalogStill(
        path = "tic-tac-toe/still.en.jpg",
        sha256 = "d0bef6539e76acb0f75e8472cedf8cebb4676b87db798139ed7d46c8d054f814",
        language = "en",
    ),
    facts = listOf(SpiralCatalogFact.PlayersTwo, SpiralCatalogFact.Turns),
    isNew = false,
)

val dots = SpiralCatalogItem(
    id = "dots",
    title = "Dots and boxes",
    description = "Close a box and you go again",
    ask = null,
    aspect = "1:1",
    runtime = "1.2",
    source = "dots/app.jsx",
    module = "dots/app.js",
    moduleSha256 = "829fd2f014f0ea1dfc71092071322852ad94e5dcaa07ce4a046c944660151710",
    manifest = "dots/manifest.json",
    still = SpiralCatalogStill(
        path = "dots/still.en.jpg",
        sha256 = "67dd8dc733c73cd1d4da2dc32542a1d4a9fa2136d12875af77a4c736979b5393",
        language = "en",
    ),
    facts = listOf(SpiralCatalogFact.PlayersTwo, SpiralCatalogFact.Turns, SpiralCatalogFact.Score),
    isNew = false,
)

val reaction = SpiralCatalogItem(
    id = "reaction",
    title = "Who's faster",
    description = "A reaction test: five tries, the average goes on the chat's table",
    ask = null,
    aspect = "1:1",
    runtime = "1.2",
    source = "reaction/app.jsx",
    module = "reaction/app.js",
    moduleSha256 = "94f803dc182edb60c4b250da87103255ccf222258370fdc6ffdc33c70288a5fd",
    manifest = "reaction/manifest.json",
    still = SpiralCatalogStill(
        path = "reaction/still.en.jpg",
        sha256 = "6e1da5b15e68ae71f6a289ff70b7b58545a982ee7ae12b763c9259be06ee8091",
        language = "en",
    ),
    facts = listOf(SpiralCatalogFact.PlayersSolo, SpiralCatalogFact.Score),
    isNew = false,
)

val seaBattle = SpiralCatalogItem(
    id = "sea-battle",
    title = "Sea battle",
    description = "Only you see your fleet; your phone answers «miss» or «hit» by itself",
    ask = null,
    aspect = "1:1",
    runtime = "1.2",
    source = "sea-battle/app.jsx",
    module = "sea-battle/app.js",
    moduleSha256 = "1cfb3e1386d217d1d3bb6dc2ae2c62e6023e1f5aca56baf05bf287e9f128a98b",
    manifest = "sea-battle/manifest.json",
    still = SpiralCatalogStill(
        path = "sea-battle/still.en.jpg",
        sha256 = "dc0c1225c2e81363a36b9cf1c51fa9b85683c50e8091712a38832b600c8de5e3",
        language = "en",
    ),
    facts = listOf(SpiralCatalogFact.PlayersTwo, SpiralCatalogFact.Secret, SpiralCatalogFact.Turns),
    isNew = false,
)

val mostLikely = SpiralCatalogItem(
    id = "most-likely",
    title = "Who's most likely to…",
    description = "The options are the people in the room; see the votes after yours",
    ask = null,
    aspect = "1:1",
    runtime = "1.2",
    source = "most-likely/app.jsx",
    module = "most-likely/app.js",
    moduleSha256 = "9793f88005b5e451f98ca4512a940a2bd9623d45c6a5bf64dcba0756d7cb42fe",
    manifest = "most-likely/manifest.json",
    still = SpiralCatalogStill(
        path = "most-likely/still.en.jpg",
        sha256 = "192087a0dfdf40cd119c90417bbcb7e0722b9c4c96429232ef56e035a4ea19ea",
        language = "en",
    ),
    facts = listOf(SpiralCatalogFact.PlayersGroup, SpiralCatalogFact.Names, SpiralCatalogFact.Shown),
    isNew = false,
)

val rsvp = SpiralCatalogItem(
    id = "rsvp",
    title = "Who's coming?",
    description = "Going, maybe or can't; the card counts down, and the silent get a reminder",
    ask = "What is it, where, and when (date and time)?",
    aspect = "1:1",
    runtime = "1.2",
    source = "rsvp/app.jsx",
    module = "rsvp/app.js",
    moduleSha256 = "d2c14c345159ee1e75c551735915d3b635c30538ee486e850e87247c06b614cb",
    manifest = "rsvp/manifest.json",
    still = SpiralCatalogStill(
        path = "rsvp/still.en.jpg",
        sha256 = "03460569cdad2722912f217349f6c915d493f81202cbc546b25c00ac3e10d74d",
        language = "en",
    ),
    facts = listOf(SpiralCatalogFact.PlayersGroup, SpiralCatalogFact.AgentFills, SpiralCatalogFact.Shown),
    isNew = false,
)

val truthDare = SpiralCatalogItem(
    id = "truth-dare",
    title = "Truth or dare",
    description = "The bottle picks you, you pick truth or dare",
    ask = null,
    aspect = "1:1",
    runtime = "1.2",
    source = "truth-dare/app.jsx",
    module = "truth-dare/app.js",
    moduleSha256 = "11d86710fe2a0f2f1bbf38b0e1b2c285006e18720efc38dcd400d5a54422c842",
    manifest = "truth-dare/manifest.json",
    still = SpiralCatalogStill(
        path = "truth-dare/still.en.jpg",
        sha256 = "ca3e7e31318fbb94ec87138c6dc50ca328b65d7f14d7005d6c57a382f39c43ca",
        language = "en",
    ),
    facts = listOf(SpiralCatalogFact.PlayersGroup, SpiralCatalogFact.Names, SpiralCatalogFact.SameForAll),
    isNew = true,
)

val backgammon = SpiralCatalogItem(
    id = "backgammon",
    title = "Backgammon",
    description = "Dice, checkers, home: first to bear off wins",
    ask = null,
    aspect = "1:1",
    runtime = "1.2",
    source = "backgammon/app.jsx",
    module = "backgammon/app.js",
    moduleSha256 = "a02c05b30402b890ad15c8fb3e9d70577f0214143d0d38bc33b55ac34b526f61",
    manifest = "backgammon/manifest.json",
    still = SpiralCatalogStill(
        path = "backgammon/still.en.jpg",
        sha256 = "878ced63aee7ebf87c370f6fd3a5be146a9f85c0c8f7fd0ec48a5618793179aa",
        language = "en",
    ),
    facts = listOf(SpiralCatalogFact.PlayersTwo, SpiralCatalogFact.Turns),
    isNew = true,
)

val fishing = SpiralCatalogItem(
    id = "fishing",
    title = "Fishing",
    description = "Five casts, whose catch weighs the most",
    ask = null,
    aspect = "1:1",
    runtime = "1.2",
    source = "fishing/app.jsx",
    module = "fishing/app.js",
    moduleSha256 = "13b4ba17723062af6d9dd1166ae915e5800edf020807a1139313df7303e75108",
    manifest = "fishing/manifest.json",
    still = SpiralCatalogStill(
        path = "fishing/still.en.jpg",
        sha256 = "de85808582d0f27e9e95ed4430f5eef2db48359b4bf8d59f5f1a18ec64d832d7",
        language = "en",
    ),
    facts = listOf(SpiralCatalogFact.PlayersSolo, SpiralCatalogFact.Score),
    isNew = true,
)

val snowman = SpiralCatalogItem(
    id = "snowman",
    title = "Melting snowman",
    description = "One seals a word, the rest save the snowman letter by letter",
    ask = null,
    aspect = "1:1",
    runtime = "1.2",
    source = "snowman/app.jsx",
    module = "snowman/app.js",
    moduleSha256 = "f170a774c33410fb249170338dcd8c8936628a3b36e15aaed571e57b11beef4b",
    manifest = "snowman/manifest.json",
    still = SpiralCatalogStill(
        path = "snowman/still.en.jpg",
        sha256 = "365e5741ca6498c1bc14b1848390732b343164bcb598fcb5114e7cb213523304",
        language = "en",
    ),
    facts = listOf(SpiralCatalogFact.PlayersGroup, SpiralCatalogFact.Secret, SpiralCatalogFact.Score),
    isNew = true,
)

/** `sections(null)`: the catalogue's order. */
val shelvesInTheCataloguesOrder = listOf(
    SpiralCatalogSection("decide", "Decide", listOf(whoWheel, dice)),
    SpiralCatalogSection("two", "For two", listOf(ticTacToe, dots, seaBattle, backgammon)),
    SpiralCatalogSection("record", "High scores", listOf(fishing)),
    SpiralCatalogSection("live", "Live", listOf(reaction)),
    SpiralCatalogSection("celebrate", "Celebrate", listOf(rsvp)),
    SpiralCatalogSection("play", "Play", listOf(mostLikely, truthDare, snowman)),
)

/** `sections(2)`: the «two» shelf first. */
val shelvesForTwo = listOf(
    SpiralCatalogSection("two", "For two", listOf(ticTacToe, dots, seaBattle, backgammon)),
    SpiralCatalogSection("decide", "Decide", listOf(whoWheel, dice)),
    SpiralCatalogSection("record", "High scores", listOf(fishing)),
    SpiralCatalogSection("live", "Live", listOf(reaction)),
    SpiralCatalogSection("celebrate", "Celebrate", listOf(rsvp)),
    SpiralCatalogSection("play", "Play", listOf(mostLikely, truthDare, snowman)),
)

/** `new_items()`. */
val newItems = listOf(fishing, snowman, backgammon, truthDare)

/** `introduction()`. */
val introductionThree = listOf(dots, whoWheel, seaBattle)

/** `search("who's", null, null)`. */
val foundForWhos = listOf(whoWheel, reaction, rsvp, mostLikely)

/** `search("battle", null, "two")`. */
val foundForBattleOnTwo = listOf(seaBattle)
