package com.mijiadirect.coui.ipc

object ProviderContract {
    const val MODULE_PACKAGE = "com.mijiadirect.coui"
    const val AUTHORITY = "com.mijiadirect.coui.provider"
    const val PROVIDER_URI_STR = "content://$AUTHORITY"
    const val DEVICES_URI_STR = "content://com.mijiadirect.coui.devices"
    const val VIRTUAL_ID_PREFIX = "mijia_direct:"

    val TRUSTED_PACKAGES: Set<String> = setOf(
        MODULE_PACKAGE,
        "com.android.systemui",
        "com.heytap.speechassist",
        "com.coloros.speechassist",
        "com.oplus.ovoicemanager",
        "com.xiaomi.smarthome",
        "com.heytap.mydevices",
    )

    // SystemUI Privileged Broadcast Actions
    const val ACTION_SYSUI_PROVIDER_PROXY = "$MODULE_PACKAGE.ACTION_SYSUI_PROVIDER_PROXY"
    const val ACTION_REFRESH_DEVICE_SPACE = "$MODULE_PACKAGE.ACTION_REFRESH_DEVICE_SPACE"
    const val ACTION_HOLD_SMARTHOME_SESSION = "$MODULE_PACKAGE.ACTION_HOLD_SMARTHOME_SESSION"
    const val ACTION_ADD_QS_TILE = "$MODULE_PACKAGE.ACTION_ADD_QS_TILE"
    const val ACTION_REMOVE_QS_TILE = "$MODULE_PACKAGE.ACTION_REMOVE_QS_TILE"
    const val ACTION_WAKE_SMARTHOME = "$MODULE_PACKAGE.ACTION_WAKE_SMARTHOME"
    const val ACTION_LAUNCH_SAFETY_CONFIRM = "$MODULE_PACKAGE.ACTION_LAUNCH_SAFETY_CONFIRM"
    const val ACTION_COLLAPSE_AND_LAUNCH_OVERLAY = "$MODULE_PACKAGE.ACTION_COLLAPSE_AND_LAUNCH_OVERLAY"
    const val ACTION_OPEN_DEVICE_SPACE = "$MODULE_PACKAGE.ACTION_OPEN_DEVICE_SPACE"
    const val ACTION_EVAL_HOME_AUTOMATION = "$MODULE_PACKAGE.ACTION_EVAL_HOME_AUTOMATION"
    const val ACTION_SYSUI_HOME_BOUNDARY_ALARM = "$MODULE_PACKAGE.ACTION_SYSUI_HOME_BOUNDARY_ALARM"
    const val ACTION_SCHEDULE_SYSUI_COUNTDOWN = "$MODULE_PACKAGE.ACTION_SCHEDULE_SYSUI_COUNTDOWN"
    const val ACTION_SYSUI_COUNTDOWN_ALARM = "$MODULE_PACKAGE.ACTION_SYSUI_COUNTDOWN_ALARM"
    const val ACTION_PING_CAMERA_BRIDGE = "$MODULE_PACKAGE.ACTION_PING_CAMERA_BRIDGE"
    const val ACTION_HANS_LEASE_TICK = "$MODULE_PACKAGE.ACTION_HANS_LEASE_TICK"

    // Provider call() Methods (all 32 methods)
    const val METHOD_TOGGLE_DEVICE = "toggle_device"
    const val METHOD_TOGGLE_POLARITY_INVERT = "toggle_polarity_invert"
    const val METHOD_MANAGE_HIDDEN_TUNER_SWITCHES = "manage_hidden_tuner_switches"
    const val METHOD_CONSUME_OPEN_OVERLAY_TOKEN = "consume_open_overlay_token"
    const val METHOD_CONSUME_PENDING_MIJIA_OPEN = "consume_pending_mijia_open"
    const val METHOD_REGISTER_CAMERA_BRIDGE = "register_camera_bridge"
    const val METHOD_REGISTER_CAMERA_SUB_BINDER = "register_camera_sub_binder"
    const val METHOD_GET_CAMERA_BRIDGE = "get_camera_bridge"
    const val METHOD_ENSURE_CAMERA_BRIDGE = "ensure_camera_bridge"
    const val METHOD_IS_CAMERA_DID = "is_camera_did"
    const val METHOD_SYNC_MANUAL_SCENES = "sync_manual_scenes"
    const val METHOD_GET_UNBOUND_TILE_CLASSES = "get_unbound_tile_classes"
    const val METHOD_SAVE_DEVICESPACE_ORDER = "save_devicespace_order"
    const val METHOD_SYSUI_EVAL_HOME_AUTOMATION = "sysui_eval_home_automation"
    const val METHOD_GET_SYSUI_HOME_ENV = "get_sysui_home_env"
    const val METHOD_SYSUI_EVAL_PERSISTED_COUNTDOWNS = "sysui_eval_persisted_countdowns"
    const val METHOD_GET_FAVORITE_DEVICES = "get_favorite_devices"
    const val METHOD_MIJIA_VOICE = "mijia_voice"
    const val METHOD_SYNC_DEVICES = "sync_devices"
    const val METHOD_SET_DEVICE_PROP = "set_device_prop"
    const val METHOD_GET_DEVICE_TUNER = "get_device_tuner"
    const val METHOD_SYSUI_CHECK_FUSE = "sysui_check_fuse"
    const val METHOD_GET_DEVICESPACE_SNAPSHOT = "get_devicespace_snapshot"
    const val METHOD_CONSUME_OPEN_DEVICESPACE_TOKEN = "consume_open_devicespace_token"
    const val METHOD_GET_DEVICE_ICON = "get_device_icon"
    const val METHOD_GET_DEVICESPACE_TUNER = "get_devicespace_tuner"
    const val METHOD_GET_DEVICE_HISTORY = "get_device_history"
    const val METHOD_SET_DEVICESPACE_PROP = "set_devicespace_prop"
    const val METHOD_CALL_DEVICESPACE_ACTION = "call_devicespace_action"
    const val METHOD_REFRESH_POWER_STATES = "refresh_power_states"
    const val METHOD_LOG = "log"
    const val METHOD_APPEND_HOOK_LOG = "append_hook_log"

    val ALLOWED_SYSUI_PROXY_METHODS: Set<String> = setOf(
        METHOD_MIJIA_VOICE,
        METHOD_REGISTER_CAMERA_BRIDGE,
        METHOD_REGISTER_CAMERA_SUB_BINDER,
        METHOD_GET_CAMERA_BRIDGE,
        METHOD_ENSURE_CAMERA_BRIDGE,
        METHOD_IS_CAMERA_DID,
        METHOD_CONSUME_PENDING_MIJIA_OPEN,
        METHOD_GET_DEVICESPACE_SNAPSHOT,
        METHOD_SAVE_DEVICESPACE_ORDER,
        METHOD_SYSUI_EVAL_PERSISTED_COUNTDOWNS,
        METHOD_TOGGLE_DEVICE,
        METHOD_TOGGLE_POLARITY_INVERT,
        METHOD_MANAGE_HIDDEN_TUNER_SWITCHES,
        METHOD_GET_DEVICESPACE_TUNER,
        METHOD_GET_DEVICE_TUNER,
        METHOD_GET_DEVICE_HISTORY,
        METHOD_SET_DEVICESPACE_PROP,
        METHOD_SET_DEVICE_PROP,
        METHOD_CALL_DEVICESPACE_ACTION,
        METHOD_SYSUI_EVAL_HOME_AUTOMATION,
        METHOD_GET_SYSUI_HOME_ENV,
        METHOD_GET_DEVICE_ICON,
        METHOD_LOG,
    )

    // Camera Bridge Binder Opcodes (com.xiaomi.smarthome ShCameraBridgeBinder)
    const val BRIDGE_CMD_PING = 1
    const val BRIDGE_CMD_GET_SNAPSHOT = 2
    const val BRIDGE_CMD_START_STREAM = 3
    const val BRIDGE_CMD_UPDATE_SURFACE = 4
    const val BRIDGE_CMD_SET_MUTE = 5
    const val BRIDGE_CMD_PTZ = 6
    const val BRIDGE_CMD_STOP_STREAM = 7
    const val BRIDGE_CMD_PREPARE_FULLSCREEN = 8
    const val BRIDGE_CMD_SMART_HOME_API = 9
    const val BRIDGE_CMD_GET_LEARNED_SCENE_ENDPOINTS = 10
    const val BRIDGE_CMD_FAST_SYNC_PING = 11
}
