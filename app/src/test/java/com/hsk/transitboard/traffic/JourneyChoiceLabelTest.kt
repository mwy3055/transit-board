package com.hsk.transitboard.traffic

import com.hsk.transitboard.traffic.live.*
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class JourneyChoiceLabelTest {
    @Test fun distinctStopsWithSameNameAndRepeatedVisitsHaveDistinctChoiceLabels() {
        fun stop(id: String, name: String, order: Int) = JourneyStop(TransitIdentity("sample",id),name,order)
        val p = JourneyLinePattern(TransitIdentity("sample","line"),"예제",JourneyMode.BUS,"예제","ordered","운행 순서","v1",
            listOf(stop("a","중앙",1),stop("b","중앙",2),stop("c","다음역",3),stop("a","중앙",4),stop("b","중앙",5),stop("d","종점",6)))
        val labels = p.boardingChoices().map(p::stopChoiceLabel)
        assertEquals(labels.size,labels.distinct().size)
        assertTrue(labels.first().contains("다음"))
        assertTrue(labels.last().contains("종점"))
    }
    @Test fun recordedGbis1000BoardingChoiceLabelsAreAllUnambiguous() = runTest {
        fun fixture(name: String) = javaClass.getResource("/traffic-live/" + name)!!.readText()
        val catalogue = LiveJourneyCatalogue(TrafficCredentials(publicData="fixture"),TrafficTransport { url,_ ->
            fixture(if(url.endsWith("getBusRouteListv2")) "gbis-route-1000.json" else "gbis-stations-1000.json")
        },File("src/main/assets/traffic/rail-catalogue-20260711.json").readText())
        val p = catalogue.searchIn("경기",JourneyMode.BUS,"1000").patterns.first()
        val choices = p.boardingChoices()
        assertTrue(choices.groupBy { it.name }.any { it.value.map { s -> s.identity }.distinct().size > 1 })
        assertEquals(choices.size,choices.map(p::stopChoiceLabel).distinct().size)
    }
}
