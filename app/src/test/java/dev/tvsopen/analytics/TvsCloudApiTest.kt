package dev.tvsopen.analytics

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import java.time.LocalDate

class TvsCloudApiTest {

    @Test
    fun parsesVerifyOtpDashboardServiceHistoryAndOverview() {
        val verifyJson = JSONObject(
            """
            {
              "StatusCode": 200,
              "Result": "success",
              "Data": [{
                "UserId": 16694803,
                "FullName": "Maddy ",
                "MobileNumber": "7200321331",
                "Email": "madhanmaddy10.95@gmail.com",
                "CityName": "Bengaluru",
                "StateName": "Karnataka",
                "Token": "jwt-token-123"
              }]
            }
            """.trimIndent()
        )
        val session = TvsCloudApi.parseVerifyOtp(verifyJson)
        assertEquals(16694803L, session.userId)
        assertEquals("Maddy", session.fullName)
        assertEquals("jwt-token-123", session.token)

        val dashJson = JSONObject(
            """
            {
              "StatusCode": 200,
              "Data": {
                "AddedVehicleList": [{
                  "VehicleId": 3866430,
                  "vehicalTypeid": 22,
                  "FRAME_NO": "MD626AK41T1F60360",
                  "SERIES": "JUPITER125",
                  "insertDate": "2026-07-04T13:53:47",
                  "totalRides": 1,
                  "totalDistanceTravelled": 6.8,
                  "topSpeed": 45.0,
                  "odometerReading": null
                }]
              }
            }
            """.trimIndent()
        )
        val vehicle = TvsCloudApi.parseDashboardVehicle(dashJson)
        assertNotNull(vehicle)
        assertEquals("MD626AK41T1F60360", vehicle!!.frameNo)
        assertEquals("JUPITER125", vehicle.series)

        val histJson = JSONObject(
            """
            {
              "StatusCode": 200,
              "Data": [
                {"status":"Closed","closedDate":"2026-08-05T12:32:11","dealerName":"PR AUTOCRAFT PRIVATE LIMITED","serviceType":"1st Free Service","jobcardId":37061,"odoMeterReading":"406","serviceMode":"Normal"},
                {"status":"Closed","closedDate":"2026-06-30T18:55:22","dealerName":"PR AUTOCRAFT PRIVATE LIMITED","serviceType":"PDI","jobcardId":35604,"odoMeterReading":"5","serviceMode":"Normal"}
              ]
            }
            """.trimIndent()
        )
        val history = TvsCloudApi.parseServiceHistory(histJson)
        assertEquals(2, history.size)
        assertEquals("1st Free Service", history[0].serviceType)
        assertEquals("406", history[0].odometerKm)

        val overviewJson = JSONObject(
            """
            {
              "StatusCode": 200,
              "Data": [{
                "odometerReading": 343.2,
                "lastFuelStatus": 5,
                "averageMileage": 47.0,
                "topSpeedOverAll": 45,
                "averageSpeedOverAll": 22.0,
                "topRPM": 5234,
                "co2Saved": "2",
                "lastUpdatedDate": "2026-07-31T08:43:29",
                "LastNRides": [{
                  "travelId": 10933592,
                  "travelStartDateTime": 1785482920065.0,
                  "travelEndDateTime": 1785487396417.0,
                  "totalDistanceOverAll": 6.8,
                  "topSpeedOverAll": 45,
                  "averageSpeedOverAll": 22.0,
                  "topRPM": 5234,
                  "averageMileage": 47.0,
                  "ecoModeTotalTime": 4466343,
                  "powerModeTotalTime": 0,
                  "rideStartLocation": "Vijaya Nagar, Bengaluru"
                }]
              }]
            }
            """.trimIndent()
        )
        val overview = TvsCloudApi.parseVehicleOverview(overviewJson)
        assertNotNull(overview)
        assertEquals(343.2, overview!!.odometerKm, 0.01)
        assertEquals(1, overview.rides.size)
        assertEquals("Vijaya Nagar, Bengaluru", overview.rides[0].startLocation)
    }

    @Test
    fun computesNextServiceFromHistoryAndOdometer() {
        val history = listOf(
            TvsServiceRecord(37061L, "1st Free Service", "Closed", "2026-08-05", "406", "PR AUTOCRAFT", "Normal"),
            TvsServiceRecord(35604L, "PDI", "Closed", "2026-06-30", "5", "PR AUTOCRAFT", "Normal"),
        )
        val plan = TvsCloudApi.computeNextServicePlan(450f, history, today = LocalDate.of(2026, 12, 15))
        assertEquals("2nd Free Service", plan.nextServiceLabel)
        assertEquals(6000, plan.nextTargetKm)
        assertEquals(5550, plan.remainingKm)
        assertEquals("1st Free Service", plan.lastServiceLabel)
        assertEquals(406, plan.lastServiceOdoKm)
        assertEquals("2027-02-01", plan.nextDueDate)
        assertEquals(48L, plan.daysRemaining)
    }
}