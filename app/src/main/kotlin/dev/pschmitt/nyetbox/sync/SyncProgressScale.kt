package dev.pschmitt.nyetbox.sync

/**
 * The steps of a sync pass with their rough share of its duration (NBC-505). Fetching the models
 * dominates, so counting steps alone made the bar jump to two thirds and then stand still.
 */
internal enum class SyncStep(val weight: Int) {
    UploadEdits(1),
    Dashboard(3),
    CustomFields(1),
    Devices(4),
    DeviceTypes(2),
    Directory(2),
    Models(24),
    RackElevations(4),
    Diagrams(6),
    Topology(2),
    Attachments(12),
}

/**
 * Turns "step X, item N of M" into one fraction for the progress bar. The fraction never goes back,
 * also when [plan] turns out longer than expected or when concurrent items report out of order.
 */
internal class SyncProgressScale(plan: Set<SyncStep>) {
    private var plan = plan
    private var highest = 0f

    @Synchronized
    fun updatePlan(steps: Set<SyncStep>) {
        plan = steps
    }

    @Synchronized
    fun fraction(step: SyncStep, completed: Int = 0, total: Int = 0): Float {
        val totalWeight = (plan + step).sumOf { it.weight }
        val before = plan.filter { it < step }.sumOf { it.weight }
        val ofStep = if (total > 0) (completed.toFloat() / total).coerceIn(0f, 1f) else 0f
        highest = maxOf(highest, (before + step.weight * ofStep) / totalWeight)
        return highest
    }
}
