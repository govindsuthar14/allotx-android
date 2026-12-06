package com.allotx.ipo

import com.bsi.geminibridge.GeminiAttachment
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDateTime

object AllotxData {
    fun buildAttachment(): GeminiAttachment {
        val ipos = JSONArray().apply {
            put(ipo("Encube Ethicals Limited", "Mainboard", "Ongoing", "625-657", 22, 14454, 226.0, "34.4%", 4972.0, "2.34x", "7 Dec 2026", "8 Dec 2026", "10 Dec 2026", "MUFG Intime India", "Apply (Long Term & Listing Gains)", "Global topical & transdermal pharma CDMO across 50+ countries; 100% OFS (₹2,830.79 Cr)."))
            put(ipo("TMC Transformers (India) Limited", "Mainboard", "Ongoing", "611-642", 23, 14766, 32.5, "5.1%", 747.5, "0.15x", "8 Dec 2026", "9 Dec 2026", "11 Dec 2026", "Exchange Portal / TBA", "Apply (Long Term)", "100% Fresh Issue (₹550 Cr); RDSO-certified railway traction transformer maker; FY26 PAT ₹95.71 Cr, EBITDA margin 31.89%."))
            put(ipo("Integris Medtech Limited", "Mainboard", "Ongoing", "450-473", 31, 14663, 14.0, "3.0%", 434.0, "0.08x", "8 Dec 2026", "9 Dec 2026", "11 Dec 2026", "KFin Technologies", "Skip / Neutral", "Adjusted P/E 46.9x vs peer avg 43.8x; FY26 PAT includes ₹169.5 Cr one-off gain; RoNW 7.47%."))
            put(ipo("Travelstack Tech Limited (TravelPlus)", "Mainboard", "Ongoing", "166-175", 85, 14875, 2.5, "1.4%", 212.5, "0.15x", "8 Dec 2026", "9 Dec 2026", "11 Dec 2026", "MUFG Intime India", "Skip", "Turned profitable in FY26 (₹43.16 Cr PAT) after two loss years; flat +1.4% GMP."))
            put(ipo("Gujarat Victory Forgings Limited", "Mainboard", "Upcoming", "142-152", 98, 14896, 17.0, "11.2%", 1666.0, "Pre-Apply", "9 Dec 2026", "10 Dec 2026", "14 Dec 2026", "KFin Technologies", "Apply (Short Term)", "Copper recycling & alloys; FY26 PAT grew 145% to ₹49.92 Cr; negative FY26 operating cash flow (-₹32.81 Cr)."))
            put(ipo("Monomark Engineering (India) Limited", "Mainboard", "Closed", "60-65", 225, 14625, 18.0, "27.7%", 4050.0, "139.82x", "4 Dec 2026", "7 Dec 2026", "9 Dec 2026", "Bigshare Services", "Short Term / Listing Gains", "139.82x oversubscribed; low PAT margin (2.12%) and ROE (2.56%)."))
            put(ipo("Matangi Rubber Limited", "Mainboard", "Allotted", "163-172", 87, 14964, 17.0, "9.9%", 1479.0, "218.26x", "3 Dec 2026", "4 Dec 2026 (OUT)", "8 Dec 2026", "Bigshare Services", "Allotted / Listing Play", "218.26x subscribed; JK Tyre supplier; 20% revenue CAGR."))
            put(ipo("Foodlink F&B Holdings (India) Limited", "Mainboard", "Listed", "181-191", 78, 14898, 1.15, "0.6%", 89.7, "3.08x", "30 Nov 2026", "1 Dec 2026", "3 Dec 2026 (Listed ₹192.15, CMP ₹191.85)", "MUFG Intime India", "Listed", "Listed at ₹192.15 (+0.6%); CMP ₹191.85 (+0.45%)."))
            put(ipo("Crystal Crop Protection Limited", "Mainboard", "Listed", "259-272", 55, 14960, 6.0, "2.2%", 330.0, "4.15x", "20 Nov 2026", "23 Nov 2026", "26 Nov 2026 (Listed ₹278.00, CMP ₹255.00)", "MUFG Intime India", "Listed", "Listed at ₹278 (+2.21%); CMP ₹255 (-6.25% below issue price)."))
            put(ipo("Vishwas Refoils & Consumer Limited", "SME", "Ongoing", "85-90", 1600, 144000, 3.0, "3.3%", 4800.0, "3.67x", "7 Dec 2026", "8 Dec 2026", "10 Dec 2026", "MUFG Intime India", "Skip", "BSE SME 100% fresh issue; min app 2 lots (₹2.88L); thin 1.15% PAT margin."))
            put(ipo("Yogiraj Powertech Limited", "SME", "Upcoming", "81-81", 1600, 129600, 4.0, "4.9%", 6400.0, "Pre-Apply", "9 Dec 2026", "10 Dec 2026", "14 Dec 2026", "Integrated Registry", "Skip / Neutral", "Fixed price ₹81 SME; min app 2 lots (₹2.59L); 0% QIB quota."))
            put(ipo("A J Packaging Limited", "SME", "Allotted", "175-180", 800, 144000, 8.0, "4.4%", 6400.0, "28.56x", "3 Dec 2026", "4 Dec 2026 (OUT)", "8 Dec 2026", "MUFG Intime India", "Allotted / Short Term", "NSE SME 28.56x subscribed; high debt/equity 1.69x."))
        }
        val root = JSONObject()
            .put("app", "AllotX")
            .put("generated_at", LocalDateTime.now().toString())
            .put("ipo_count", ipos.length())
            .put("ipos", ipos)
        return GeminiAttachment.json("allotx_ipos", root.toString())
    }

    private fun ipo(
        name: String, segment: String, status: String, priceBand: String,
        lotSize: Int, lotPrice: Int, gmp: Double, gmpPct: String,
        estLotProfit: Double, subscription: String, closeDate: String,
        allotmentDate: String, listingDate: String, registrar: String,
        verdict: String, notes: String
    ) = JSONObject()
        .put("name", name)
        .put("segment", segment)
        .put("status", status)
        .put("price_band_inr", priceBand)
        .put("lot_size", lotSize)
        .put("lot_price_inr", lotPrice)
        .put("gmp_inr", gmp)
        .put("gmp_pct", gmpPct)
        .put("est_profit_per_lot_inr", estLotProfit)
        .put("subscription", subscription)
        .put("close_date", closeDate)
        .put("allotment_date", allotmentDate)
        .put("listing_date", listingDate)
        .put("registrar", registrar)
        .put("verdict", verdict)
        .put("notes", notes)
}
