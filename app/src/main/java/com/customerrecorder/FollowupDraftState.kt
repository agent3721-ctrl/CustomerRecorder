package com.customerrecorder

/** Keep the independent opportunity section when confirmed tasks are saved. */
fun List<FollowupDraft>.withoutSavedTasks(
    goal: String, state: String, missing: String, pilot: String
): List<FollowupDraft> {
    if (listOf(goal, state, missing, pilot).all { it.isBlank() }) return emptyList()
    val original = firstOrNull() ?: FollowupDraft("", "", "", "", "", "", "", "")
    return listOf(original.copy(quote = "", description = "", missingInfo = "", action = "",
        owner = "", dueDate = "", opportunityGoal = goal, currentState = state,
        missingData = missing, pilot = pilot))
}

/** Keep unconfirmed tasks when the opportunity section is saved. */
fun List<FollowupDraft>.withoutSavedOpportunity(): List<FollowupDraft> =
    filter { it.action.isNotBlank() }
        .map { it.copy(opportunityGoal = "", currentState = "", missingData = "", pilot = "") }
