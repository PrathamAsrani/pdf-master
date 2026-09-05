package app.pdfmaster.core.ai

/**
 * Turns a classifier label into words a person would actually type.
 *
 * The bundled classifier speaks ImageNet, which is a zoologist's vocabulary, not
 * a reader's: a photograph of a horse comes back as "sorrel", a cat as "tabby",
 * a lorry as "trailer truck". Someone asking "is there a horse in this?" would
 * be told no, which is worse than useless — it is wrong.
 *
 * So each raw label is expanded into the everyday word plus its obvious
 * category. Multi-word labels ("Maltese dog") already carry their own common
 * noun and are left alone; [DocumentQa] tokenises them anyway.
 *
 * This is a curated list, not a complete one. An unmapped label is passed
 * through unchanged — the failure mode is a label that reads oddly, never a
 * label that claims something the classifier did not see.
 */
internal object PageLabels {

    fun expand(rawLabel: String): List<String> {
        val label = rawLabel.trim().lowercase()
        if (label.isEmpty()) return emptyList()
        val mapped = SYNONYMS[label] ?: return listOf(label)
        return (mapped + label).distinct()
    }

    /**
     * Raw ImageNet label to the words people use for it. Weighted towards what
     * someone is plausibly photographing and then asking about.
     */
    private val SYNONYMS: Map<String, List<String>> = mapOf(
        // Animals whose ImageNet name is not the word anyone would use.
        "sorrel" to listOf("horse", "animal"),
        "zebra" to listOf("zebra", "animal"),
        "tabby" to listOf("cat", "animal"),
        "tiger cat" to listOf("cat", "animal"),
        "egyptian cat" to listOf("cat", "animal"),
        "persian cat" to listOf("cat", "animal"),
        "siamese cat" to listOf("cat", "animal"),
        "ox" to listOf("cow", "cattle", "animal"),
        "water buffalo" to listOf("buffalo", "cattle", "animal"),
        "bighorn" to listOf("sheep", "animal"),
        "ram" to listOf("sheep", "animal"),
        "hog" to listOf("pig", "animal"),
        "wild boar" to listOf("pig", "animal"),
        "indian elephant" to listOf("elephant", "animal"),
        "african elephant" to listOf("elephant", "animal"),
        "macaque" to listOf("monkey", "animal"),
        "langur" to listOf("monkey", "animal"),
        "peacock" to listOf("peacock", "bird", "animal"),
        "hen" to listOf("chicken", "bird", "animal"),
        "cock" to listOf("rooster", "chicken", "bird", "animal"),

        // Vehicles.
        "minivan" to listOf("van", "car", "vehicle"),
        "cab" to listOf("taxi", "car", "vehicle"),
        "beach wagon" to listOf("car", "vehicle"),
        "sports car" to listOf("car", "vehicle"),
        "convertible" to listOf("car", "vehicle"),
        "limousine" to listOf("car", "vehicle"),
        "jeep" to listOf("car", "vehicle"),
        "trailer truck" to listOf("truck", "lorry", "vehicle"),
        "tow truck" to listOf("truck", "vehicle"),
        "moped" to listOf("scooter", "bike", "vehicle"),
        "motor scooter" to listOf("scooter", "bike", "vehicle"),
        "mountain bike" to listOf("bicycle", "bike", "vehicle"),
        "school bus" to listOf("bus", "vehicle"),
        "trolleybus" to listOf("bus", "vehicle"),
        "minibus" to listOf("bus", "vehicle"),

        // Paper and screens — what a scanned page often classifies as.
        "envelope" to listOf("envelope", "paper", "document"),
        "menu" to listOf("menu", "paper", "document"),
        "web site" to listOf("screenshot", "screen"),
        "notebook" to listOf("laptop", "computer"),
        "laptop" to listOf("laptop", "computer"),
        "monitor" to listOf("screen", "monitor"),
        "screen" to listOf("screen"),
        "book jacket" to listOf("book", "cover"),
        "comic book" to listOf("comic", "book"),
        "packet" to listOf("packet", "packaging"),
        "carton" to listOf("box", "carton", "packaging"),

        // Money and documents people photograph.
        "wallet" to listOf("wallet", "money"),
        "purse" to listOf("purse", "bag"),
        "crossword puzzle" to listOf("puzzle", "paper"),
        "rule" to listOf("ruler"),
        "digital watch" to listOf("watch", "clock"),
        "analog clock" to listOf("clock"),
    )
}
