/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.api.rules

/**
 * The place of an emoji in Matrix's SAS table by its English name, in any case; `null` for a name it doesn't have.
 * The app's own names and pictures are by that place (`verification_emoji_NN`).
 */
fun sasEmojiIndex(name: String): Int? = indexByName[name.trim().lowercase()]

// Once each in the spec; "Spanner", "Aeroplane" and "Globe" are its words.
private val indexByName: Map<String, Int> = """
    Dog, Cat, Lion, Horse, Unicorn, Pig, Elephant, Rabbit,
    Panda, Rooster, Penguin, Turtle, Fish, Octopus, Butterfly, Flower,
    Tree, Cactus, Mushroom, Globe, Moon, Cloud, Fire, Banana,
    Apple, Strawberry, Corn, Pizza, Cake, Heart, Smiley, Robot,
    Hat, Glasses, Spanner, Santa, Thumbs Up, Umbrella, Hourglass, Clock,
    Gift, Light Bulb, Book, Pencil, Paperclip, Scissors, Lock, Key,
    Hammer, Telephone, Flag, Train, Bicycle, Aeroplane, Rocket, Trophy,
    Ball, Guitar, Trumpet, Bell, Anchor, Headphones, Folder, Pin,
"""
    .trimIndent()
    .split(',')
    .map { it.trim().lowercase() }
    .filter { it.isNotEmpty() }
    .withIndex()
    .associate { (index, name) -> name to index }
