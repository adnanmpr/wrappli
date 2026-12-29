package net.wzmn.wrappli.manager

import android.content.Context
import androidx.annotation.StringRes

/**
 * What changed in the apps themselves (the shell template), in words for the user. Each app
 * remembers the last note it was built with ([AppRecord.notesSeen]); an update shows only the
 * notes after that.
 *
 * Add a note here whenever a change to the shell is something a user would notice. Numbers only
 * grow; never renumber or remove a note.
 */
object TemplateNotes {
    class Note(val number: Int, @StringRes val text: Int)

    val all = listOf(
        Note(1, R.string.scr_note_1),
        Note(2, R.string.scr_note_2),
        Note(3, R.string.scr_note_3),
        Note(4, R.string.scr_note_4),
        Note(5, R.string.scr_note_5),
        Note(6, R.string.scr_note_6),
        Note(7, R.string.scr_note_7),
        Note(8, R.string.scr_note_8),
        Note(9, R.string.scr_note_9),
        Note(10, R.string.scr_note_10),
        Note(11, R.string.scr_note_11),
        Note(12, R.string.scr_note_12),
        Note(13, R.string.scr_note_13),
        Note(14, R.string.scr_note_14),
        Note(15, R.string.scr_note_15),
        Note(16, R.string.scr_note_16),
        Note(17, R.string.scr_note_17),
        Note(18, R.string.scr_note_18),
        Note(19, R.string.scr_note_19),
        Note(20, R.string.scr_note_20),
        Note(21, R.string.scr_note_21),
        Note(22, R.string.scr_note_22),
        Note(23, R.string.scr_note_23),
        Note(24, R.string.scr_note_24),
        Note(25, R.string.scr_note_25),
        Note(26, R.string.scr_note_26),
        Note(27, R.string.scr_note_27),
        Note(28, R.string.scr_note_28),
        Note(29, R.string.scr_note_29),
        Note(30, R.string.scr_note_30),
        Note(31, R.string.scr_note_31),
        Note(32, R.string.scr_note_32),
        Note(33, R.string.scr_note_33),
        Note(34, R.string.scr_note_34),
        Note(35, R.string.scr_note_35),
        Note(36, R.string.scr_note_36),
        Note(37, R.string.scr_note_37),
        Note(38, R.string.scr_note_38),
        Note(39, R.string.scr_note_39),
        Note(40, R.string.scr_note_40),
        Note(41, R.string.scr_note_41),
        Note(42, R.string.scr_note_42),
        Note(43, R.string.lock_note_43),
        Note(44, R.string.lang_note_44),
        Note(45, R.string.err_note_45),
        Note(46, R.string.us_note_46),
        Note(47, R.string.hosts_note_47),
        Note(48, R.string.shortcut_note_48),
        Note(49, R.string.ab_note_49),
        Note(50, R.string.oal_note_50),
        Note(51, R.string.inst_note_51),
        Note(52, R.string.cut_note_52),
        Note(53, R.string.reader_note_53),
        Note(54, R.string.refresh_note_54),
        Note(55, R.string.notif_note_55),
        Note(56, R.string.notif_note_56),
        Note(57, R.string.oal_note_57),
        Note(58, R.string.saver_note_58),
        Note(59, R.string.oal_note_59),
        Note(60, R.string.media_note_60),
        Note(61, R.string.ext_note_61),
        Note(62, R.string.media_note_62),
        Note(63, R.string.press_note_63),
        Note(64, R.string.press_note_64),
        Note(65, R.string.press_note_65),
        Note(66, R.string.press_note_66),
        Note(67, R.string.press_note_67),
        Note(68, R.string.press_note_68),
        Note(69, R.string.cover_note_69),
        Note(70, R.string.ext_note_70),
        Note(71, R.string.video_note_71),
        Note(72, R.string.popup_note_72),
        Note(73, R.string.offline_note_73),
        Note(74, R.string.offline_note_74),
        Note(75, R.string.offline_note_75),
        Note(76, R.string.refresh_note_76),
        Note(77, R.string.login_note_77),
        Note(78, R.string.headertap_note_78),
        Note(79, R.string.screen_note_79),
        Note(80, R.string.linecolor_note_80),
        Note(81, R.string.headerpull_note_81),
        Note(82, R.string.menuhidden_note_82),
        Note(83, R.string.splash_note_83),
        Note(84, R.string.links_note_84),
        Note(85, R.string.incognito_note_85),
        Note(86, R.string.header_note_86),
        Note(87, R.string.pull_note_87),
        Note(88, R.string.passkeys_note_88),
        Note(89, R.string.passwords_note_89),
        Note(90, R.string.passwords_note_90),
        Note(91, R.string.passwords_note_91),
        Note(92, R.string.passwords_note_92),
        Note(93, R.string.video_turn_note_93),
        Note(94, R.string.blank_page_note_94),
        Note(95, R.string.links_note_95),
        Note(96, R.string.files_note_96),
        Note(97, R.string.links_note_97),
        Note(98, R.string.themed_note_98),
        Note(99, R.string.away_note_99),
        Note(100, R.string.video_note_100),
        Note(101, R.string.video_note_101),
        Note(102, R.string.download_note_102),
        Note(103, R.string.extension_note_103),
    )

    val latest: Int get() = all.maxOf { it.number }

    /** The notes an app built with note [seen] has not got yet. */
    fun since(context: Context, seen: Int): List<String> =
        all.filter { it.number > seen }.map { context.getString(it.text) }
}
