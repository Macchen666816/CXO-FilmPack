package dev.cxo.filmpack.app

import android.net.Uri
import android.os.ParcelFileDescriptor
import android.test.InstrumentationTestCase
import dev.cxo.filmpack.app.post.*
import dev.cxo.filmpack.core.PostProcessSettings
import java.io.File

/** Real encoders and files, including failures and cancellation after output begins. */
@Suppress("DEPRECATION")
class BatchPhotoExporterTest : InstrumentationTestCase() {
    private val context get() = instrumentation.targetContext
    private val directory get() = File(context.cacheDir,"batch-export-test").apply {mkdirs()}
    private fun source(name: String) = File(directory,name).also { target ->
        instrumentation.context.assets.open("photo-mosaic.png").use {input ->target.outputStream().use {input.copyTo(it)}}
    }
    private fun destination() = BatchPhotoDestination {name,_ -> Uri.fromFile(File(directory,name).also {check(it.createNewFile())})}
    override fun tearDown() {directory.deleteRecursively();super.tearDown()}

    fun testFailedPhotoDoesNotStopQueueAndFrozenSettingsMatchSingleExport() {
        val first=source("first.png");val last=source("last.png")
        val bad=File(directory,"broken.RW2").apply {writeText("not a photograph")}
        val original=first.readBytes()
        PhotoProcessor(context).use {engine -> GrainPackStore(context).use {store ->
            val film=engine.films.first {it.token == "KodakPortra400"}
            val settings=BatchPhotoSettings(film,73,GrainSettings(),PostEditingSettings(
                PostProcessSettings(exposureEv=-.7f,contrast=21,saturation=-17),
                EdgeDefectSettings("fuitelum1",63,EdgePosition.LEFT,72)),ExportSettings(ExportFormat.TIFF,maxLongEdge=173))
            val states=mutableListOf<BatchPhotoProgress>()
            val result=BatchPhotoExporter(context,engine,store,emptyList()).run(
                listOf(Uri.fromFile(first),Uri.fromFile(bad),Uri.fromFile(last)),settings,destination(),states::add) {false}
            assertEquals(3,result.total);assertEquals(2,result.succeeded);assertEquals(1,result.failures.size)
            assertEquals("broken.RW2",result.failures.single().name)
            assertFalse(result.cancelled);assertEquals(0,result.remaining)
            assertEquals(100,states.last().percent)
            assertTrue(states.zipWithNext().all {(a,b)->a.percent<=b.percent})
            assertTrue(first.readBytes().contentEquals(original))
            val outputs=directory.listFiles()!!.filter {it.extension == "tif"}
            assertEquals("Failed output is removed",2,outputs.size)
            val expected=File(directory,"expected.tif")
            engine.export(Uri.fromFile(first),film,Uri.fromFile(expected),{},{false},
                intensity=settings.intensity,post=settings.post,settings=settings.export)
            for(output in outputs) assertTrue("Batch must use the frozen single-photo parameters",expected.readBytes().contentEquals(output.readBytes()))
        }}
    }

    fun testCancelRemovesCurrentOutputKeepsCompletedAndSkipsRest() {
        val sources=listOf(source("first.png"),source("cancel.png"),source("not-started.png"))
        PhotoProcessor(context).use {engine -> GrainPackStore(context).use {store ->
            val film=engine.films.first {it.token == "KodakPortra400"}
            val settings=BatchPhotoSettings(film,100,GrainSettings(),PostEditingSettings(),ExportSettings(ExportFormat.TIFF))
            var cancelled=false;var reachedPartial=false
            val result=BatchPhotoExporter(context,engine,store,emptyList()).run(sources.map(Uri::fromFile),settings,destination(),{state ->
                if(state.index == 2 && state.itemPercent in 10..98) {reachedPartial=true;cancelled=true}
            }) {cancelled}
            assertTrue(reachedPartial);assertTrue(result.cancelled)
            assertEquals(1,result.succeeded);assertEquals(0,result.failures.size);assertEquals(2,result.remaining)
            assertEquals("Only completed output survives",1,directory.listFiles()!!.count {it.extension == "tif"})
            assertTrue(sources.all {it.isFile})
        }}
    }

    fun testMixedActualRawAndProRawUseExistingExportRoutes() {
        val sources=listOf("P1035087.RW2","IMG_3046.DNG").map {name ->File(directory,name).also {file ->
            ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand("cat /data/local/tmp/$name")).use {input ->
                file.outputStream().use {input.copyTo(it)}
            }
            assertTrue("Stage actual RAW $name",file.length()>1_000_000)
        }}
        PhotoProcessor(context).use {engine -> GrainPackStore(context).use {store ->
            val film=engine.films.first {it.token == "KodakPortra400"}
            val settings=BatchPhotoSettings(film,100,GrainSettings(),PostEditingSettings(
                PostProcessSettings(exposureEv=-1f)),ExportSettings(ExportFormat.TIFF,maxLongEdge=173))
            val result=BatchPhotoExporter(context,engine,store,emptyList()).run(sources.map(Uri::fromFile),settings,destination(),{}) {false}
            assertEquals("${result.failures}",2,result.succeeded);assertTrue(result.failures.isEmpty())
            val actual=directory.listFiles()!!.filter {it.extension == "tif"}.associateBy {it.name.substringBefore("-cxo-")}
            for(source in sources) {
                val expected=File(directory,"expected-${source.name}.tif")
                engine.export(Uri.fromFile(source),film,Uri.fromFile(expected),{},{false},post=settings.post,settings=settings.export)
                assertTrue("Batch RAW must match the established export entry",expected.readBytes().contentEquals(actual.getValue(source.nameWithoutExtension).readBytes()))
            }
        }}
    }
}
