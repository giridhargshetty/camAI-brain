package com.camlink.core.ptp

/** PTP (ISO 15740) codes, plus the Nikon vendor extensions this app uses. */
object PtpOp {
    const val GET_DEVICE_INFO = 0x1001
    const val OPEN_SESSION = 0x1002
    const val CLOSE_SESSION = 0x1003
    const val GET_STORAGE_IDS = 0x1004
    const val GET_OBJECT_HANDLES = 0x1007
    const val GET_OBJECT_INFO = 0x1008
    const val GET_OBJECT = 0x1009
    const val GET_THUMB = 0x100A
    const val INITIATE_CAPTURE = 0x100E
    const val GET_DEVICE_PROP_DESC = 0x1014
    const val GET_DEVICE_PROP_VALUE = 0x1015
    const val SET_DEVICE_PROP_VALUE = 0x1016

    // Nikon vendor extension
    const val NIKON_GET_LARGE_THUMB = 0x90C4
    const val NIKON_GET_EVENT = 0x90C7
    const val NIKON_DEVICE_READY = 0x90C8
}

object PtpResponse {
    const val OK = 0x2001
    const val GENERAL_ERROR = 0x2002
    const val SESSION_NOT_OPEN = 0x2003
    const val OPERATION_NOT_SUPPORTED = 0x2005
    const val ACCESS_DENIED = 0x200F
    const val DEVICE_BUSY = 0x2019
    const val INVALID_DEVICE_PROP_VALUE = 0x201C
    const val SESSION_ALREADY_OPEN = 0x201E

    fun name(code: Int): String = when (code) {
        OK -> "OK"
        GENERAL_ERROR -> "GeneralError"
        SESSION_NOT_OPEN -> "SessionNotOpen"
        OPERATION_NOT_SUPPORTED -> "OperationNotSupported"
        ACCESS_DENIED -> "AccessDenied"
        DEVICE_BUSY -> "DeviceBusy"
        INVALID_DEVICE_PROP_VALUE -> "InvalidDevicePropValue"
        SESSION_ALREADY_OPEN -> "SessionAlreadyOpen"
        else -> "0x%04X".format(code)
    }
}

object PtpEventCode {
    const val OBJECT_ADDED = 0x4002
    const val DEVICE_PROP_CHANGED = 0x4006
    const val CAPTURE_COMPLETE = 0x400D
    const val NIKON_OBJECT_ADDED_IN_SDRAM = 0xC101
}

object PtpProp {
    const val BATTERY_LEVEL = 0x5001
    const val WHITE_BALANCE = 0x5005
    const val F_NUMBER = 0x5007
    const val FOCUS_MODE = 0x500A
    const val EXPOSURE_TIME = 0x500D
    const val EXPOSURE_PROGRAM_MODE = 0x500E
    const val EXPOSURE_INDEX = 0x500F // ISO
    const val EXPOSURE_BIAS = 0x5010
    const val FOCAL_LENGTH = 0x5008 // u32, 1/100 mm
    const val STILL_CAPTURE_MODE = 0x5013 // drive mode

    // Nikon vendor properties (codes and units checked against libgphoto2 camlibs/ptp2)
    const val NIKON_LENS_ID = 0xD0E0
    const val NIKON_FOCAL_MIN = 0xD0E3 // u32, 1/100 mm
    const val NIKON_FOCAL_MAX = 0xD0E4 // u32, 1/100 mm
    const val NIKON_MAX_AP_AT_MIN_FOCAL = 0xD0E5 // u16, 1/100
    const val NIKON_MAX_AP_AT_MAX_FOCAL = 0xD0E6 // u16, 1/100
    const val NIKON_LIGHT_METER = 0xD10A // i8, 1/12 EV
    const val NIKON_FLASH_OPEN = 0xD1C0 // u8, read-only
}

/** Still capture (drive) mode values: standard + Nikon. */
object DriveMode {
    const val SINGLE = 0x0001L
    const val BURST = 0x0002L // Nikon: continuous high
    const val NIKON_CONTINUOUS_LOW = 0x8010L
    const val NIKON_TIMER = 0x8011L
    const val NIKON_QUIET = 0x8016L
}

object PtpFormat {
    const val UNDEFINED = 0x3000 // Nikon reports NEF this way
    const val ASSOCIATION = 0x3001
    const val EXIF_JPEG = 0x3801
    const val TIFF = 0x380D
}

object PtpType {
    const val INT8 = 0x0001
    const val UINT8 = 0x0002
    const val INT16 = 0x0003
    const val UINT16 = 0x0004
    const val INT32 = 0x0005
    const val UINT32 = 0x0006
    const val INT64 = 0x0007
    const val UINT64 = 0x0008
    const val STR = 0xFFFF
}

object ContainerType {
    const val COMMAND = 1
    const val DATA = 2
    const val RESPONSE = 3
    const val EVENT = 4
}

class PtpException(message: String, val responseCode: Int? = null) : Exception(message)
