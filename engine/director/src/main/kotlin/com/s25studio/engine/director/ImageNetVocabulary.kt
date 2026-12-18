package com.s25studio.engine.director

/**
 * Maps the 1000 ImageNet classes of the bundled EfficientNet-Lite2 scene model to the words the
 * [SceneClassifier] keyword table understands. ImageNet is fine-grained ("golden retriever",
 * "desktop computer", "carbonara"); ML Kit's base labeler has only ~400 coarse labels and no
 * "laptop" or "monitor", which is why a desk could come out as "Vehicle".
 *
 * Returns null for classes that say nothing useful about how to photograph the scene.
 */
object ImageNetVocabulary {
    private val objects: Map<Int, String> = buildMap {
        fun put(word: String, vararg ids: Int) = ids.forEach { put(it, word) }
        fun range(word: String, r: IntRange) = r.forEach { put(it, word) }
        // Vehicles (land, water, air).
        put("vehicle", 403, 404, 405, 407, 408, 436, 444, 450, 466, 468, 472, 484, 510, 511, 547, 554, 555, 561, 565, 569, 573, 575, 576,
            586, 595, 603, 609, 612, 625, 627, 628, 654, 656, 660, 661, 665, 670, 671, 675, 690, 705, 717, 734, 751, 757, 779, 780, 802,
            803, 812, 814, 817, 820, 829, 833, 847, 864, 866, 867, 870, 871, 874, 880, 895, 913, 914)
        put("car wheel", 479, 535, 581)
        // Computers, screens and electronics: a product/desk scene, not a vehicle.
        put("computer", 508, 527, 590, 620, 662, 664, 673, 681, 742, 782, 810, 851, 878, 916)
        put("gadget", 409, 447, 481, 482, 485, 487, 528, 530, 531, 592, 598, 605, 613, 632, 650, 688, 732, 745, 754, 759, 761, 826, 848)
        // Furniture and rooms.
        put("furniture", 423, 431, 453, 493, 495, 516, 520, 526, 532, 548, 559, 564, 619, 703, 736, 765, 831, 846, 857, 894)
        put("room", 406, 415, 424, 454, 467, 498, 509, 582, 624, 762, 788, 860, 865)
        put("kitchen", 534, 544, 567, 651, 760, 766, 827, 859, 891, 909)
        // Food and drink.
        put("plate", 923, 809, 659)
        range("food", 924..965); put("food", 987)
        put("drink", 440, 441, 503, 504, 505, 550, 572, 653, 737, 849, 898, 899, 901, 907, 966, 967, 968, 969)
        // People-centred classes.
        put("person", 400, 411, 433, 445, 457, 459, 474, 501, 552, 568, 578, 601, 608, 610, 614, 617, 638, 639, 652, 655, 689, 697, 735,
            775, 834, 841, 842, 869, 887, 906, 981, 982, 983)
        put("wedding", 982)
        // Sport.
        put("sport", 416, 422, 429, 430, 543, 560, 574, 602, 615, 702, 722, 746, 747, 752, 768, 795, 805, 852, 890)
        // Buildings and city.
        put("building", 410, 425, 442, 449, 483, 497, 500, 538, 580, 634, 663, 668, 698, 727, 743, 832, 853, 858, 863, 873, 900, 915)
        put("bridge", 821, 839, 888)
        put("street", 637, 640, 704, 707, 919, 920)
        // Products people photograph on a table.
        put("product", 414, 455, 551, 584, 585, 626, 629, 631, 679, 711, 720, 748, 773, 830, 836, 837, 838, 883, 893)
        put("watch", 531, 826)
        put("shoe", 502, 514, 630, 770, 774)
        put("book", 917, 918, 921, 446, 549)
        put("menu", 922)
        // Nature.
        put("mountain", 970, 980); put("cliff", 972); put("valley", 979)
        put("sea", 973, 976, 977, 978); put("lake", 975); put("water", 974)
        put("flower", 984, 985, 986); put("plant", 988, 989, 990, 991, 992, 993, 994, 995, 996, 997, 998)
        put("toy", 611, 719, 850)
        put("stage", 819, 854)
    }

    /** Canonical keyword for an ImageNet class index (0-based, without background), or null. */
    fun canonical(index: Int): String? = when (index) {
        in 7..24, in 80..100, in 127..146 -> "bird"
        in 151..268, in 281..285 -> "dog".takeIf { index <= 268 } ?: "cat"
        in 0..6, in 25..79, in 101..126, in 147..150, in 269..280, in 286..397 -> when (index) {
            in 300..326 -> "insect"
            else -> "animal"
        }
        else -> objects[index]
    }
}
