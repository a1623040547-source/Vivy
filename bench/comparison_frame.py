"""Check both photo modes with the local Compose ui-unit AAR and kotlinc, offline."""
import os
from pathlib import Path
import subprocess
import tempfile
import zipfile

root = Path(__file__).resolve().parents[1]
source = (root / 'android/app/RoomComparisonDetail.kt').read_text()
start = source.index('private fun comparisonBounds(')
bounds = source[start:source.index('\n}', start) + 2]
test = """
import androidx.compose.ui.unit.Constraints
import kotlin.math.roundToInt
""" + bounds + """
fun main() {
    // 360dp wide portrait: a forced 480dp frame used to overdraw 30dp at each end.
    check(comparisonBounds(Constraints(360,360,0,420),.75f,true).maxHeight==420)
    check(comparisonBounds(Constraints(360,360,0,420),.75f,false).maxHeight==240)
    check(comparisonBounds(Constraints(360,360,0,420),1.5f,true).maxHeight==240)
    for (density in listOf(1f,2.625f,4f)) {
        for (width in listOf(240,315,316,360,600,960)) {
            val w=(width*density).roundToInt()
            for (limit in listOf(180,420)) {
                val parent=Constraints(w,w,0,(limit*density).roundToInt())
                for (ratio in listOf(.1f,.75f,1f,1.15f,2f,7f)) for (slide in listOf(true,false)) {
                    val frame=comparisonBounds(parent,ratio,slide)
                    check(frame.hasFixedHeight && frame.hasFixedWidth && frame.maxWidth==w)
                    check(frame.maxHeight in 1..parent.maxHeight) { "Overflow: $frame outside $parent" }
                }
            }
        }
    }
    println("PASS portrait threshold, landscape, side by side, 432 constrained photo frames")
}
"""
cache = Path(os.environ.get('GRADLE_USER_HOME', Path.home()/'.gradle')) / 'caches/modules-2/files-2.1'
aar = next(cache.glob('androidx.compose.ui/ui-unit-android/*/*/ui-unit-release.aar'))
compiler = ['bash', os.environ['KOTLINC']] if 'KOTLINC' in os.environ else ['kotlinc']
with tempfile.TemporaryDirectory() as temp:
    with zipfile.ZipFile(aar) as archive:
        archive.extract('classes.jar', temp)
    Path(temp, 'Frame.kt').write_text(test)
    subprocess.run(compiler + ['-cp','classes.jar','Frame.kt','-include-runtime','-d','frame.jar'],cwd=temp,check=True)
    subprocess.run(['java','-cp','frame.jar'+os.pathsep+'classes.jar','FrameKt'],cwd=temp,check=True)
