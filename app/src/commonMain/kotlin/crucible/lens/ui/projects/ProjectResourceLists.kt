package crucible.lens.ui.projects

internal enum class SampleGroupBy(val label: String) {
    NONE("None"), TYPE("Type"), DATE("Date"), OWNER("Owner")
}

internal enum class DatasetGroupBy(val label: String) {
    NONE("None"), MEASUREMENT("Measurement"), INSTRUMENT("Instrument"),
    DATE("Date"), FORMAT("Format"), SESSION("Session"), OWNER("Owner")
}
