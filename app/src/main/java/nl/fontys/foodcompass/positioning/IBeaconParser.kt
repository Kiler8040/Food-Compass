package nl.fontys.foodcompass.positioning

/**
 * Parses Apple iBeacon manufacturer data (company id 0x004C), which is the format proposed for
 * the TEL0168 beacons: shared UUID for Food Compass, major = store, minor = beacon.
 *
 * Layout of the manufacturer-specific bytes (after the company id):
 *  [0]=0x02 [1]=0x15 [2..17]=UUID [18..19]=major [20..21]=minor [22]=measured power
 */
object IBeaconParser {
    const val APPLE_COMPANY_ID = 0x004C

    data class IBeacon(val uuid: String, val major: Int, val minor: Int, val txPower: Int)

    fun parse(manufacturerData: ByteArray?): IBeacon? {
        if (manufacturerData == null || manufacturerData.size < 23) return null
        if (manufacturerData[0] != 0x02.toByte() || manufacturerData[1] != 0x15.toByte()) return null

        val hex = manufacturerData.copyOfRange(2, 18).joinToString("") { "%02X".format(it) }
        val uuid = "${hex.substring(0, 8)}-${hex.substring(8, 12)}-${hex.substring(12, 16)}-" +
            "${hex.substring(16, 20)}-${hex.substring(20, 32)}"
        val major = ((manufacturerData[18].toInt() and 0xFF) shl 8) or (manufacturerData[19].toInt() and 0xFF)
        val minor = ((manufacturerData[20].toInt() and 0xFF) shl 8) or (manufacturerData[21].toInt() and 0xFF)
        val txPower = manufacturerData[22].toInt() // signed byte, dBm at 1 m
        return IBeacon(uuid, major, minor, txPower)
    }

    /** Prefix used as a scan filter so Android only wakes us for iBeacons with our UUID. */
    fun filterData(uuid: String): Pair<ByteArray, ByteArray> {
        val uuidBytes = uuid.replace("-", "").chunked(2).map { it.toInt(16).toByte() }
        val data = byteArrayOf(0x02, 0x15) + uuidBytes.toByteArray() + ByteArray(5)
        val mask = ByteArray(2) { 0xFF.toByte() } + ByteArray(16) { 0xFF.toByte() } + ByteArray(5)
        return data to mask
    }

    /** Prefix that matches any iBeacon, whatever its UUID (for finding misconfigured beacons). */
    fun anyIBeaconFilterData(): Pair<ByteArray, ByteArray> =
        byteArrayOf(0x02, 0x15) to byteArrayOf(0xFF.toByte(), 0xFF.toByte())
}
