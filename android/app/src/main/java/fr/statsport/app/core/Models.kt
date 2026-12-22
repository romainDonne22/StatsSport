package fr.statsport.app.core

import org.json.JSONObject

// ---------------------------------------------------------------------------
// Modèles (miroirs des chaînes JSON produites par app/src/main/python/core.py)
// ---------------------------------------------------------------------------

data class DlResult(val ok: Boolean, val error: String?, val downloaded: Int,
                    val skipped: Int, val errors: List<String>)

data class ImResult(val ok: Boolean, val imported: Int, val duplicate: Int,
                    val errors: List<String>)

data class StatsResult(val ok: Boolean, val error: String?, val summary: Map<String, Int>)

data class StatsInfo(val lastCalcAt: String?, val nbAtCalc: Int?, val activities: Int)

data class Monthly(val month: String, val km: Double, val hours: Double,
                   val bySport: Map<String, Double> = emptyMap())

data class ActRow(val id: Long, val date: String, val sport: String, val km: Double?,
                  val dur: Double?, val elev: Double?, val hr: Double?,
                  val power: Double?, val file: String?)

data class DashData(val count: Int, val km: Double, val hours: Double, val elev: Double,
                    val monthly: List<Monthly>, val activities: List<ActRow>)

data class PointRow(val t: Double?, val hr: Double?, val power: Double?)

data class TriYear(val year: Int, val swim: Double, val cycle: Double, val run: Double)

data class TriData(val totals: Map<String, Double>, val byYear: List<TriYear>)

data class Record(val cat: String, val pace: Double?, val time: Double?,
                  val effKm: Double?, val date: String?)

data class CapCell(val year: Int, val cells: Map<String, Double?>,
                   val dates: Map<String, String>, val times: Map<String, Double?> = emptyMap())

data class ExRow(val pct: String, val speed: Double, val pace: String, val type: String)

data class EvoPoint(val year: Int, val cat: String, val paceMin: Double)

data class DistYear(val year: Int, val km: Double)

data class CapData(val records: List<Record>, val table: List<CapCell>,
                   val vmaRef: Double?, val vmaSrc: String?,
                   val exercises: List<ExRow>, val evolution: List<EvoPoint>,
                   val totalKm: Double = 0.0, val distByYear: List<DistYear> = emptyList())

data class VeloRecord(val cat: String, val time: Double?, val speed: Double?, val date: String?, val powerW: Double? = null)

data class VeloCell(val year: Int, val cells: Map<String, Double?>,
                    val longestKm: Double?, val maxd: Double?)

data class CurvePoint(val group: String, val d: Int, val wkg: Double, val src: String)

data class VeloYearStacked(
    val year: Int,
    val outdoorKm: Double,
    val virtualKm: Double,
    val totalKm: Double,
)

data class VeloData(val records: List<VeloRecord>,
                    val longestKm: Double?, val longestDate: String?,
                    val maxd: Double?, val maxdDate: String?,
                    val table: List<VeloCell>, val curve: List<CurvePoint>,
                    val excluded: List<String>, val weights: Map<String, List<Double>>,
                    val pwSince: String?,
                    val totalKm: Double = 0.0, val distByYear: List<DistYear> = emptyList(),
                    val distByYearStacked: List<VeloYearStacked> = emptyList())

data class SwimCell(val year: Int, val cells: Map<String, Double?>)

data class SwimDetail(val year: Int, val cat: String, val time: Double?,
                      val date: String?, val m: Double?)

data class SwimData(val records: List<Record>, val table: List<SwimCell>,
                    val detail: List<SwimDetail>,
                    val totalKm: Double = 0.0, val distByYear: List<DistYear> = emptyList())

data class HrZone(val name: String, val lo: Double, val hi: Double)

data class HrGroup(val key: String, val title: String, val n: Int,
                   val from: String, val to: String, val hrMin: Double,
                   val hrMax: Double, val zones: List<HrZone>)

data class HrData(val groups: List<HrGroup>)

// ---------------------------------------------------------------------------
// Parsing
// ---------------------------------------------------------------------------

object Models {

    private fun JSONObject.s(key: String): String? =
        if (has(key) && !isNull(key)) getString(key) else null

    private fun JSONObject.d(key: String): Double? =
        if (has(key) && !isNull(key)) getDouble(key) else null

    private fun JSONObject.i(key: String): Int? =
        if (has(key) && !isNull(key)) getInt(key) else null

    private fun JSONObject.cellMap(key: String): Map<String, Double?> {
        val o = optJSONObject(key) ?: return emptyMap()
        val res = mutableMapOf<String, Double?>()
        val keys = o.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            res[k] = if (o.isNull(k)) null else o.getDouble(k)
        }
        return res
    }

    private fun JSONObject.stringMap(key: String): Map<String, String> {
        val o = optJSONObject(key) ?: return emptyMap()
        val res = mutableMapOf<String, String>()
        val keys = o.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            res[k] = o.getString(k)
        }
        return res
    }

    private fun parseRecords(o: JSONObject): List<Record> {
        val arr = o.optJSONArray("records") ?: return emptyList()
        return (0 until arr.length()).map {
            val r = arr.getJSONObject(it)
            Record(r.s("cat") ?: "", r.d("pace"), r.d("time"), r.d("eff_km"), r.s("date"))
        }
    }

    private fun parseDistByYear(o: JSONObject): List<DistYear> {
        val arr = o.optJSONArray("dist_by_year") ?: return emptyList()
        return (0 until arr.length()).map {
            val d = arr.getJSONObject(it)
            DistYear(d.optInt("year"), d.optDouble("km"))
        }
    }

    fun dl(j: String): DlResult {
        val o = JSONObject(j)
        val errs = (0 until (o.optJSONArray("errors")?.length() ?: 0))
            .map { o.getJSONArray("errors").optString(it) }
        return DlResult(o.optBoolean("ok"), o.s("error"), o.optInt("downloaded"),
            o.optInt("skipped"), errs)
    }

    fun im(j: String): ImResult {
        val o = JSONObject(j)
        val errs = (0 until (o.optJSONArray("errors")?.length() ?: 0))
            .map { o.getJSONArray("errors").optString(it) }
        return ImResult(o.optBoolean("ok"), o.optInt("imported"), o.optInt("duplicate"), errs)
    }

    fun stats(j: String): StatsResult {
        val o = JSONObject(j)
        val summary = o.optJSONObject("summary")?.let { s ->
            s.keys().asSequence().associateWith { s.optInt(it) }
        } ?: emptyMap()
        return StatsResult(o.optBoolean("ok"), o.s("error"), summary)
    }

    fun statsInfo(j: String): StatsInfo {
        val o = JSONObject(j)
        return StatsInfo(o.s("last_calc_at"), o.i("nb_activites"), o.optInt("activities"))
    }

    fun dash(j: String): DashData {
        val o = JSONObject(j)
        val monthly = (0 until (o.optJSONArray("monthly")?.length() ?: 0)).map { i ->
            val m = o.getJSONArray("monthly").getJSONObject(i)
            val bySport = mutableMapOf<String, Double>()
            m.optJSONObject("by_sport")?.let { bs ->
                for (k in bs.keys()) {
                    bySport[k] = bs.optDouble(k)
                }
            }
            Monthly(m.s("month") ?: "", m.optDouble("km"), m.optDouble("hours"), bySport)
        }
        val acts = (0 until (o.optJSONArray("activities")?.length() ?: 0)).map {
            val a = o.getJSONArray("activities").getJSONObject(it)
            ActRow(a.optLong("id"), a.s("date") ?: "", a.s("sport") ?: "",
                a.d("km"), a.d("dur"), a.d("elev"), a.d("hr"), a.d("power"), a.s("file"))
        }
        return DashData(o.optInt("count"), o.optDouble("km"), o.optDouble("hours"),
            o.optDouble("elev"), monthly, acts)
    }

    fun points(j: String): List<PointRow> {
        val o = JSONObject(j)
        val arr = o.optJSONArray("points") ?: return emptyList()
        return (0 until arr.length()).map {
            val p = arr.getJSONObject(it)
            PointRow(p.d("t"), p.d("hr"), p.d("power"))
        }
    }

    fun tri(j: String): TriData {
        val o = JSONObject(j)
        val totals = o.optJSONObject("totals")?.let { t ->
            t.keys().asSequence().associateWith { t.optDouble(it) }
        } ?: emptyMap()
        val byYear = (0 until (o.optJSONArray("by_year")?.length() ?: 0)).map {
            val y = o.getJSONArray("by_year").getJSONObject(it)
            TriYear(y.optInt("year"), y.optDouble("swim"),
                y.optDouble("cycle"), y.optDouble("run"))
        }
        return TriData(totals, byYear)
    }

    fun cap(j: String): CapData {
        val o = JSONObject(j)
        val table = (0 until (o.optJSONArray("table")?.length() ?: 0)).map {
            val t = o.getJSONArray("table").getJSONObject(it)
            CapCell(t.optInt("year"), t.cellMap("cells"), t.stringMap("dates"), t.cellMap("times"))
        }
        val exercises = (0 until (o.optJSONArray("exercises")?.length() ?: 0)).map {
            val e = o.getJSONArray("exercises").getJSONObject(it)
            ExRow(e.s("pct") ?: "", e.optDouble("speed"), e.s("pace") ?: "", e.s("type") ?: "")
        }
        val evolution = (0 until (o.optJSONArray("evolution")?.length() ?: 0)).map {
            val e = o.getJSONArray("evolution").getJSONObject(it)
            EvoPoint(e.optInt("year"), e.s("cat") ?: "", e.optDouble("pace_min"))
        }
        return CapData(parseRecords(o), table, o.d("vma_ref"), o.s("vma_src"),
            exercises, evolution, o.optDouble("total_km"), parseDistByYear(o))
    }

    fun velo(j: String): VeloData {
        val o = JSONObject(j)
        val records = (0 until (o.optJSONArray("records")?.length() ?: 0)).map {
            val r = o.getJSONArray("records").getJSONObject(it)
            VeloRecord(r.s("cat") ?: "", r.d("time"), r.d("speed"), r.s("date"), r.d("power_w"))
        }
        val table = (0 until (o.optJSONArray("table")?.length() ?: 0)).map {
            val t = o.getJSONArray("table").getJSONObject(it)
            VeloCell(t.optInt("year"), t.cellMap("cells"), t.d("longest_km"), t.d("maxd"))
        }
        val curve = (0 until (o.optJSONArray("curve")?.length() ?: 0)).map {
            val c = o.getJSONArray("curve").getJSONObject(it)
            CurvePoint(c.s("group") ?: "", c.optInt("d"), c.optDouble("wkg"), c.s("src") ?: "")
        }
        val excluded = (0 until (o.optJSONArray("excluded")?.length() ?: 0))
            .map { o.getJSONArray("excluded").optString(it) }
        val weights = o.optJSONObject("weights")?.let { w ->
            w.keys().asSequence().associateWith { k ->
                val a = w.getJSONArray(k)
                listOf(a.getDouble(0), a.getDouble(1))
            }
        } ?: emptyMap()
        val distByYearStacked = (0 until (o.optJSONArray("dist_by_year_stacked")?.length() ?: 0)).map {
            val s = o.getJSONArray("dist_by_year_stacked").getJSONObject(it)
            VeloYearStacked(s.optInt("year"), s.optDouble("outdoor_km"), s.optDouble("virtual_km"), s.optDouble("total_km"))
        }
        return VeloData(records, o.d("longest_km"), o.s("longest_date"),
            o.d("maxd"), o.s("maxd_date"), table, curve, excluded, weights, o.s("pw_since"),
            o.optDouble("total_km"), parseDistByYear(o), distByYearStacked)
    }

    fun swim(j: String): SwimData {
        val o = JSONObject(j)
        val table = (0 until (o.optJSONArray("table")?.length() ?: 0)).map {
            val t = o.getJSONArray("table").getJSONObject(it)
            SwimCell(t.optInt("year"), t.cellMap("cells"))
        }
        val detail = (0 until (o.optJSONArray("detail")?.length() ?: 0)).map {
            val d = o.getJSONArray("detail").getJSONObject(it)
            SwimDetail(d.optInt("year"), d.s("cat") ?: "", d.d("time"), d.s("date"), d.d("m"))
        }
        return SwimData(parseRecords(o), table, detail, o.optDouble("total_km"), parseDistByYear(o))
    }

    fun hr(j: String): HrData {
        val o = JSONObject(j)
        val groups = (0 until (o.optJSONArray("groups")?.length() ?: 0)).map { gi ->
            val g = o.getJSONArray("groups").getJSONObject(gi)
            val zones = (0 until (g.optJSONArray("zones")?.length() ?: 0)).map { zi ->
                val z = g.getJSONArray("zones").getJSONObject(zi)
                HrZone(z.s("name") ?: "", z.optDouble("lo"), z.optDouble("hi"))
            }
            HrGroup(g.s("key") ?: "", g.s("title") ?: "", g.optInt("n"),
                g.s("from") ?: "", g.s("to") ?: "", g.optDouble("hr_min"),
                g.optDouble("hr_max"), zones)
        }
        return HrData(groups)
    }
}
