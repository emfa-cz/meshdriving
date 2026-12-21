package io.meshdriving.app.protocol

/**
 * MeshCore companion protocol constants.
 *
 * References:
 *  - meshcore-dev/MeshCore docs/companion_protocol.md and examples/companion_radio/MyMesh.cpp
 *  - meshcore-go/meshcore-go companion/constants.go
 */
object Cmd {
    const val APP_START = 0x01
    const val SEND_TXT_MSG = 0x02
    const val SEND_CHANNEL_TXT_MSG = 0x03
    const val GET_CONTACTS = 0x04
    const val GET_DEVICE_TIME = 0x05
    const val SET_DEVICE_TIME = 0x06
    const val SEND_SELF_ADVERT = 0x07
    const val SET_ADVERT_NAME = 0x08
    const val ADD_UPDATE_CONTACT = 0x09
    const val SYNC_NEXT_MESSAGE = 0x0A
    const val SET_RADIO_PARAMS = 0x0B
    const val SET_RADIO_TX_POWER = 0x0C
    const val RESET_PATH = 0x0D
    const val SET_ADVERT_LATLON = 0x0E
    const val REMOVE_CONTACT = 0x0F
    const val SHARE_CONTACT = 0x10
    const val EXPORT_CONTACT = 0x11
    const val IMPORT_CONTACT = 0x12
    const val REBOOT = 0x13
    const val GET_BATT_AND_STORAGE = 0x14
    const val SET_TUNING_PARAMS = 0x15
    const val DEVICE_QUERY = 0x16
    const val EXPORT_PRIVATE_KEY = 0x17
    const val IMPORT_PRIVATE_KEY = 0x18
    const val SEND_RAW_DATA = 0x19
    const val SEND_LOGIN = 0x1A
    const val SEND_STATUS_REQ = 0x1B
    const val HAS_CONNECTION = 0x1C
    const val LOGOUT = 0x1D
    const val GET_CONTACT_BY_KEY = 0x1E
    const val GET_CHANNEL = 0x1F
    const val SET_CHANNEL = 0x20
    const val SIGN_START = 0x21
    const val SIGN_DATA = 0x22
    const val SIGN_FINISH = 0x23
    const val SEND_TRACE_PATH = 0x24
    const val SET_DEVICE_PIN = 0x25
    const val SET_OTHER_PARAMS = 0x26
    const val SEND_TELEMETRY_REQ = 0x27
    const val GET_CUSTOM_VARS = 0x28
    const val SET_CUSTOM_VAR = 0x29
    const val GET_ADVERT_PATH = 0x2A
    const val GET_TUNING_PARAMS = 0x2B
    const val SEND_BINARY_REQ = 0x32
    const val FACTORY_RESET = 0x33
    const val SEND_PATH_DISCOVERY_REQ = 0x34
    const val SET_FLOOD_SCOPE_KEY = 0x36
    const val SEND_CONTROL_DATA = 0x37
    const val GET_STATS = 0x38
    const val SEND_ANON_REQ = 0x39
    const val SET_AUTO_ADD_CONFIG = 0x3A
    const val GET_AUTO_ADD_CONFIG = 0x3B
    const val GET_ALLOWED_REPEAT_FREQ = 0x3C
    const val SET_PATH_HASH_MODE = 0x3D
    const val SEND_CHANNEL_DATA = 0x3E
    const val SET_DEFAULT_FLOOD_SCOPE = 0x3F
    const val GET_DEFAULT_FLOOD_SCOPE = 0x40
    const val SEND_RAW_PACKET = 0x41
    const val RUN_CLI_COMMAND = 0x42
}

object Resp {
    const val OK = 0x00
    const val ERR = 0x01
    const val CONTACTS_START = 0x02
    const val CONTACT = 0x03
    const val END_OF_CONTACTS = 0x04
    const val SELF_INFO = 0x05
    const val SENT = 0x06
    const val CONTACT_MSG_RECV = 0x07
    const val CHANNEL_MSG_RECV = 0x08
    const val CURR_TIME = 0x09
    const val NO_MORE_MESSAGES = 0x0A
    const val EXPORT_CONTACT = 0x0B
    const val BATT_AND_STORAGE = 0x0C
    const val DEVICE_INFO = 0x0D
    const val PRIVATE_KEY = 0x0E
    const val DISABLED = 0x0F
    const val CONTACT_MSG_RECV_V3 = 0x10
    const val CHANNEL_MSG_RECV_V3 = 0x11
    const val CHANNEL_INFO = 0x12
    const val SIGN_START = 0x13
    const val SIGNATURE = 0x14
    const val CUSTOM_VARS = 0x15
    const val ADVERT_PATH = 0x16
    const val TUNING_PARAMS = 0x17
    const val STATS = 0x18
    const val AUTO_ADD_CONFIG = 0x19
    const val ALLOWED_REPEAT_FREQ = 0x1A
    const val CHANNEL_DATA_RECV = 0x1B
    const val DEFAULT_FLOOD_SCOPE = 0x1C
}

object Push {
    const val ADVERT = 0x80
    const val PATH_UPDATED = 0x81
    const val SEND_CONFIRMED = 0x82
    const val MSG_WAITING = 0x83
    const val RAW_DATA = 0x84
    const val LOGIN_SUCCESS = 0x85
    const val LOGIN_FAIL = 0x86
    const val STATUS_RESPONSE = 0x87
    const val LOG_RX_DATA = 0x88
    const val TRACE_DATA = 0x89
    const val NEW_ADVERT = 0x8A
    const val TELEMETRY_RESPONSE = 0x8B
    const val BINARY_RESPONSE = 0x8C
    const val PATH_DISCOVERY_RESPONSE = 0x8D
    const val CONTROL_DATA = 0x8E
    const val CONTACT_DELETED = 0x8F
    const val CONTACTS_FULL = 0x90
}

object ErrCode {
    fun name(code: Int): String = when (code) {
        1 -> "Unsupported command"
        2 -> "Not found"
        3 -> "Table full"
        4 -> "Bad state"
        5 -> "File I/O error"
        6 -> "Illegal argument"
        else -> "Error $code"
    }
}

object AdvType {
    const val NONE = 0
    const val CHAT = 1
    const val REPEATER = 2
    const val ROOM = 3
    const val SENSOR = 4

    fun label(type: Int): String = when (type) {
        CHAT -> "Chat node"
        REPEATER -> "Repeater"
        ROOM -> "Room server"
        SENSOR -> "Sensor"
        NONE -> "Node"
        else -> "Node"
    }

    fun short(type: Int): String = when (type) {
        CHAT -> "CHAT"
        REPEATER -> "RPT"
        ROOM -> "ROOM"
        SENSOR -> "SENS"
        NONE -> "NODE"
        else -> "NODE"
    }
}

object RouteType {
    const val TRANSPORT_FLOOD = 0
    const val FLOOD = 1
    const val DIRECT = 2
    const val TRANSPORT_DIRECT = 3

    fun isFlood(route: Int) = route == FLOOD || route == TRANSPORT_FLOOD
    fun label(route: Int) = when (route) {
        TRANSPORT_FLOOD -> "Flood (scoped)"
        FLOOD -> "Flood"
        DIRECT -> "Direct"
        TRANSPORT_DIRECT -> "Direct (scoped)"
        else -> "Unknown"
    }
}

object PayloadType {
    const val REQ = 0
    const val RESPONSE = 1
    const val TXT_MSG = 2
    const val ACK = 3
    const val ADVERT = 4
    const val GRP_TXT = 5
    const val GRP_DATA = 6
    const val ANON_REQ = 7
    const val PATH = 8
    const val TRACE = 9
    const val MULTIPART = 10
    const val CONTROL = 11
    const val RAW_CUSTOM = 15

    fun label(type: Int): String = when (type) {
        REQ -> "Request"
        RESPONSE -> "Response"
        TXT_MSG -> "Text message"
        ACK -> "Ack"
        ADVERT -> "Advert"
        GRP_TXT -> "Group text"
        GRP_DATA -> "Group data"
        ANON_REQ -> "Anon request"
        PATH -> "Path return"
        TRACE -> "Trace"
        MULTIPART -> "Multipart"
        CONTROL -> "Control"
        RAW_CUSTOM -> "Raw"
        else -> "Type $type"
    }

    fun short(type: Int): String = when (type) {
        REQ -> "REQ"
        RESPONSE -> "RESP"
        TXT_MSG -> "TEXT"
        ACK -> "ACK"
        ADVERT -> "ADV"
        GRP_TXT -> "GRP"
        GRP_DATA -> "GDAT"
        ANON_REQ -> "ANON"
        PATH -> "PATH"
        TRACE -> "TRACE"
        MULTIPART -> "MPART"
        CONTROL -> "CTRL"
        RAW_CUSTOM -> "RAW"
        else -> "T$type"
    }
}

object BleUuids {
    const val SERVICE = "6e400001-b5a3-f393-e0a9-e50e24dcca9e"
    const val RX_WRITE = "6e400002-b5a3-f393-e0a9-e50e24dcca9e"
    const val TX_NOTIFY = "6e400003-b5a3-f393-e0a9-e50e24dcca9e"
    const val CCCD = "00002902-0000-1000-8000-00805f9b34fb"
    const val CLIENT_CONFIG = "00002902-0000-1000-8000-00805f9b34fb"
}
