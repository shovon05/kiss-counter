package com.android.kissi

/**
 * Generates warm, celebratory milestone messages for the gift experience.
 */
object GiftMilestones {

    private val exactMilestones = mapOf(
        0 to "Waiting for the very first kiss...",
        1 to "First kiss! The sweetest beginning.",
        5 to "5 kisses! My heart is already smiling.",
        10 to "10 kisses! Double digits of pure affection.",
        25 to "25 kisses! Quarter-century of sweet moments.",
        50 to "50 kisses! Halfway to a hundred hugs & kisses.",
        100 to "100 kisses! Century of love unlocked!",
        250 to "250 kisses! Endless warmth with you.",
        500 to "500 kisses! Forever isn't long enough.",
        1000 to "1,000 kisses! You are my favorite person in the world."
    )

    private val rotatingSweetLines = listOf(
        "Caught another sweet kiss!",
        "My favorite sound in the world.",
        "Saving this moment forever.",
        "One more kiss in our love jar.",
        "Heart status: completely melted."
    )

    fun allMilestones(): List<Pair<Int, String>> =
        exactMilestones.entries
            .filter { it.key > 0 }
            .sortedBy { it.key }
            .map { it.key to it.value }

    fun messageForCount(count: Int): String {
        exactMilestones[count]?.let { return it }
        if (count <= 0) return exactMilestones.getValue(0)
        return rotatingSweetLines[count % rotatingSweetLines.size]
    }
}
