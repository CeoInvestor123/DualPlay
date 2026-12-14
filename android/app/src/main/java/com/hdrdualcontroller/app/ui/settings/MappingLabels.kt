// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
// Generated table: button names of each controller layout (strings_mapping_labels.xml).

package com.hdrdualcontroller.app.ui.settings

import androidx.annotation.StringRes
import com.hdrdualcontroller.app.R
import com.hdrdualcontroller.app.input.ControllerLayout
import com.hdrdualcontroller.app.input.MapSource

@StringRes
fun mappingLabel(layout: ControllerLayout, source: MapSource): Int = when(layout)
{
		ControllerLayout.PLAYSTATION -> when(source)
		{
			MapSource.CROSS -> R.string.map_label_playstation_cross
			MapSource.MOON -> R.string.map_label_playstation_moon
			MapSource.BOX -> R.string.map_label_playstation_box
			MapSource.PYRAMID -> R.string.map_label_playstation_pyramid
			MapSource.L1 -> R.string.map_label_playstation_l1
			MapSource.R1 -> R.string.map_label_playstation_r1
			MapSource.L2 -> R.string.map_label_playstation_l2
			MapSource.R2 -> R.string.map_label_playstation_r2
			MapSource.L3 -> R.string.map_label_playstation_l3
			MapSource.R3 -> R.string.map_label_playstation_r3
			MapSource.DPAD_UP -> R.string.map_label_playstation_dpad_up
			MapSource.DPAD_DOWN -> R.string.map_label_playstation_dpad_down
			MapSource.DPAD_LEFT -> R.string.map_label_playstation_dpad_left
			MapSource.DPAD_RIGHT -> R.string.map_label_playstation_dpad_right
			MapSource.SHARE -> R.string.map_label_playstation_share
			MapSource.OPTIONS -> R.string.map_label_playstation_options
			MapSource.TOUCHPAD -> R.string.map_label_playstation_touchpad
			MapSource.PS -> R.string.map_label_playstation_ps
			MapSource.MUTE -> R.string.map_label_playstation_mute
			MapSource.EDGE_RIGHT_BACK -> R.string.map_label_playstation_edge_right_back
			MapSource.EDGE_LEFT_BACK -> R.string.map_label_playstation_edge_left_back
			MapSource.EDGE_RIGHT_FN -> R.string.map_label_playstation_edge_right_fn
			MapSource.EDGE_LEFT_FN -> R.string.map_label_playstation_edge_left_fn
		}
		ControllerLayout.XBOX -> when(source)
		{
			MapSource.CROSS -> R.string.map_label_xbox_cross
			MapSource.MOON -> R.string.map_label_xbox_moon
			MapSource.BOX -> R.string.map_label_xbox_box
			MapSource.PYRAMID -> R.string.map_label_xbox_pyramid
			MapSource.L1 -> R.string.map_label_xbox_l1
			MapSource.R1 -> R.string.map_label_xbox_r1
			MapSource.L2 -> R.string.map_label_xbox_l2
			MapSource.R2 -> R.string.map_label_xbox_r2
			MapSource.L3 -> R.string.map_label_xbox_l3
			MapSource.R3 -> R.string.map_label_xbox_r3
			MapSource.DPAD_UP -> R.string.map_label_xbox_dpad_up
			MapSource.DPAD_DOWN -> R.string.map_label_xbox_dpad_down
			MapSource.DPAD_LEFT -> R.string.map_label_xbox_dpad_left
			MapSource.DPAD_RIGHT -> R.string.map_label_xbox_dpad_right
			MapSource.SHARE -> R.string.map_label_xbox_share
			MapSource.OPTIONS -> R.string.map_label_xbox_options
			MapSource.TOUCHPAD -> R.string.map_label_xbox_touchpad
			MapSource.PS -> R.string.map_label_xbox_ps
			MapSource.MUTE -> R.string.map_label_xbox_mute
			MapSource.EDGE_RIGHT_BACK -> R.string.map_label_xbox_edge_right_back
			MapSource.EDGE_LEFT_BACK -> R.string.map_label_xbox_edge_left_back
			MapSource.EDGE_RIGHT_FN -> R.string.map_label_xbox_edge_right_fn
			MapSource.EDGE_LEFT_FN -> R.string.map_label_xbox_edge_left_fn
		}
		ControllerLayout.SWITCH -> when(source)
		{
			MapSource.CROSS -> R.string.map_label_switch_cross
			MapSource.MOON -> R.string.map_label_switch_moon
			MapSource.BOX -> R.string.map_label_switch_box
			MapSource.PYRAMID -> R.string.map_label_switch_pyramid
			MapSource.L1 -> R.string.map_label_switch_l1
			MapSource.R1 -> R.string.map_label_switch_r1
			MapSource.L2 -> R.string.map_label_switch_l2
			MapSource.R2 -> R.string.map_label_switch_r2
			MapSource.L3 -> R.string.map_label_switch_l3
			MapSource.R3 -> R.string.map_label_switch_r3
			MapSource.DPAD_UP -> R.string.map_label_switch_dpad_up
			MapSource.DPAD_DOWN -> R.string.map_label_switch_dpad_down
			MapSource.DPAD_LEFT -> R.string.map_label_switch_dpad_left
			MapSource.DPAD_RIGHT -> R.string.map_label_switch_dpad_right
			MapSource.SHARE -> R.string.map_label_switch_share
			MapSource.OPTIONS -> R.string.map_label_switch_options
			MapSource.TOUCHPAD -> R.string.map_label_switch_touchpad
			MapSource.PS -> R.string.map_label_switch_ps
			MapSource.MUTE -> R.string.map_label_switch_mute
			MapSource.EDGE_RIGHT_BACK -> R.string.map_label_switch_edge_right_back
			MapSource.EDGE_LEFT_BACK -> R.string.map_label_switch_edge_left_back
			MapSource.EDGE_RIGHT_FN -> R.string.map_label_switch_edge_right_fn
			MapSource.EDGE_LEFT_FN -> R.string.map_label_switch_edge_left_fn
		}
		ControllerLayout.OTHER -> when(source)
		{
			MapSource.CROSS -> R.string.map_label_other_cross
			MapSource.MOON -> R.string.map_label_other_moon
			MapSource.BOX -> R.string.map_label_other_box
			MapSource.PYRAMID -> R.string.map_label_other_pyramid
			MapSource.L1 -> R.string.map_label_other_l1
			MapSource.R1 -> R.string.map_label_other_r1
			MapSource.L2 -> R.string.map_label_other_l2
			MapSource.R2 -> R.string.map_label_other_r2
			MapSource.L3 -> R.string.map_label_other_l3
			MapSource.R3 -> R.string.map_label_other_r3
			MapSource.DPAD_UP -> R.string.map_label_other_dpad_up
			MapSource.DPAD_DOWN -> R.string.map_label_other_dpad_down
			MapSource.DPAD_LEFT -> R.string.map_label_other_dpad_left
			MapSource.DPAD_RIGHT -> R.string.map_label_other_dpad_right
			MapSource.SHARE -> R.string.map_label_other_share
			MapSource.OPTIONS -> R.string.map_label_other_options
			MapSource.TOUCHPAD -> R.string.map_label_other_touchpad
			MapSource.PS -> R.string.map_label_other_ps
			MapSource.MUTE -> R.string.map_label_other_mute
			MapSource.EDGE_RIGHT_BACK -> R.string.map_label_other_edge_right_back
			MapSource.EDGE_LEFT_BACK -> R.string.map_label_other_edge_left_back
			MapSource.EDGE_RIGHT_FN -> R.string.map_label_other_edge_right_fn
			MapSource.EDGE_LEFT_FN -> R.string.map_label_other_edge_left_fn
		}
}
