package com.openband.app.metrics

/**
 * Model coefficients, fitted to one year of one person's exported scores, so they suit that person.
 * Errors quoted come from fitting the oldest 70% and testing on the newest 30%, with inputs that
 * were already computed; expect larger errors on inputs measured live.
 */
data class Calibration(
    // Recovery, 1..99. zHrv is of ln(HRV); both z-scores are against the previous 30 nights.
    // Average error 7.9 points.
    val recoveryIntercept: Double = 31.78,
    val recoveryHrv: Double = 14.57,
    val recoveryRhr: Double = -1.49,
    val recoveryPerHourAsleep: Double = 4.30,

    // Strain, 0..21: scale * ln(1 + load / knee). Average error 0.85 on workouts.
    // Loads above about 178 were never seen in fitting.
    val strainScale: Double = 3.96,
    val strainKnee: Double = 3.92,

    // Workout energy: minutes * (perBeat * avgBpm + perMinute) + intercept.
    val kcalPerBeat: Double = 0.181,
    val kcalPerMinute: Double = -14.9932,
    val kcalIntercept: Double = -4.6452,

    // Sleep score, 0..100. Average error 4.2 with consistency, 5.2 without.
    val sleepIntercept: Double = -11.5955,
    val sleepDuration: Double = 0.5318,
    val sleepEfficiency: Double = 0.1866,
    val sleepConsistency: Double = 0.4744,
    val sleepNoConsistencyIntercept: Double = 10.9122,
    val sleepNoConsistencyDuration: Double = 0.5392,
    val sleepNoConsistencyEfficiency: Double = 0.298,
    val consistencyIntercept: Double = 81.1913,
    val consistencyPerMinute: Double = -0.1261,

    /**
     * Heart rate reserve below which time outside workouts adds no strain. Without it, sitting
     * around all day would add up to a hard workout. ASSUMPTION: chosen so an ordinary day without
     * workouts lands near that person's typical rest-day strain; to be checked on full-day recordings.
     */
    val activeReserve: Double = 0.30,
)
