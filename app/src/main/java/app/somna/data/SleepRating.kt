package app.somna.data

internal enum class SleepRating { LOW, NEAR_LOW, RECOMMENDED, NEAR_HIGH, HIGH }

// National Sleep Foundation, Sleep Health 2015, table 2 (doi:10.1016/j.sleh.2014.12.010).
// Hours per 24 h, including naps. The outer range includes durations that may suit some
// people. The color is a guide to duration, independent of the dated personal goal.
enum class SleepGuide(val recommended: IntRange, val extended: IntRange) {
    NEWBORN(14..17, 11..19),
    INFANT(12..15, 10..18),
    TODDLER(11..14, 9..16),
    PRESCHOOL(10..13, 8..14),
    SCHOOL(9..11, 7..12),
    TEEN(8..10, 7..11),
    YOUNG_ADULT(7..9, 6..11),
    ADULT(7..9, 6..10),
    OLDER_ADULT(7..8, 5..9);

    internal fun rate(duration: Long): SleepRating {
        // Match the whole minutes displayed by the diary and widgets.
        val minutes = duration / MINUTE
        return when {
            minutes < extended.first * 60 -> SleepRating.LOW
            minutes < recommended.first * 60 -> SleepRating.NEAR_LOW
            minutes <= recommended.last * 60 -> SleepRating.RECOMMENDED
            minutes <= extended.last * 60 -> SleepRating.NEAR_HIGH
            else -> SleepRating.HIGH
        }
    }
}

internal val SleepProfile.sleepGuide: SleepGuide?
    get() = when (years.toIntOrNull()) {
        0 -> when (months.toIntOrNull()) {
            in 0..3 -> SleepGuide.NEWBORN
            in 4..11 -> SleepGuide.INFANT
            else -> null
        }
        in 1..2 -> SleepGuide.TODDLER
        in 3..5 -> SleepGuide.PRESCHOOL
        in 6..13 -> SleepGuide.SCHOOL
        in 14..17 -> SleepGuide.TEEN
        in 18..25 -> SleepGuide.YOUNG_ADULT
        in 26..64 -> SleepGuide.ADULT
        in 65..120 -> SleepGuide.OLDER_ADULT
        else -> null
    }
