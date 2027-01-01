#!/bin/bash
set -eu
out=$(mktemp -d)
cd "$(dirname "$0")/.."
{
  echo 'package app.vivy.android; import java.security.MessageDigest; final class Gateway {'
  sed -n '/^  static String hash(byte\[\] bytes)/,/^  }/p' android/kernel/Gateway.java
  echo '}'
} > "$out/Gateway.java"
javac -cp "$1" -d "$out" android/kernel/ViewObservations.java bench/ViewObservationsTest.java
java -cp "$1:$out" app.vivy.android.ViewObservationsTest
javac -cp "$1" -d "$out" android/kernel/TaskNotice.java android/bridge/WidgetRoute.java bench/WidgetCheck.java
java -ea -cp "$1:$out" app.vivy.android.WidgetCheck
javac -cp "$1" -d "$out" android/environment/SharedText.java bench/SharedTextTest.java
java -ea -cp "$1:$out" app.vivy.android.SharedTextTest
python3 -B bench/widget_paging.py
preview=$(find application/skills -path '*/ui_preview/skill.json' -type f)
test -f "$preview"
javac -cp "$1" -d "$out" "$out/Gateway.java" android/skills/VerificationRuns.java "${preview%/*}/native/PreviewCase.java" bench/VerificationRunsTest.java
java -cp "$1:$out" app.vivy.android.VerificationRunsTest "$out"
{
  echo 'package app.vivy.android; import org.json.*; final class PlatformExecutor {'
  sed -n '/^  static final String NAME=/p' android/kernel/PlatformExecutor.java
  echo '} final class Operations {'
  sed -n '/^  static JSONObject catalog()/,/^  }/p' android/bridge/Operations.java
  echo '}'
} > "$out/Operations.java"
javac -cp "$1" -d "$out" "$out/Gateway.java" "$out/Operations.java" android/mobile/DraftExport.java android/features/ModelAdapter.java android/kernel/NativeTools.java android/kernel/RoomScratch.java android/kernel/PlanHandoff.java android/kernel/ChatHistory.java android/kernel/ChatWire.java android/kernel/ModelFailure.java android/kernel/PlanTransport.java bench/CheckoutReplay.java bench/ProviderTest.java
# The desktop JSON jar exposes methods absent from Android's org.json.
sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}/platforms/android-36/android.jar"
if [ -f "$sdk" ]; then
  javac -proc:none -cp "$sdk:$out" -d "$out/android-check" android/kernel/NativeTools.java
fi
java -cp "$1:$out" app.vivy.android.ProviderTest
javac -cp "$1:$out" -d "$out" android/kernel/ImageGeneration.java android/kernel/ConnectionCapabilities.java bench/ConnectionCapabilitiesTest.java
java -cp "$1:$out" app.vivy.android.ConnectionCapabilitiesTest
javac -cp "$1:$out" -d "$out" android/environment/RoutineFiles.java bench/RoutineTest.java
java -cp "$1:$out" app.vivy.android.RoutineTest
javac -cp "$1:$out" -d "$out" android/environment/NoteScope.java bench/NoteScopeTest.java
java -cp "$1:$out" app.vivy.android.NoteScopeTest
javac -cp "$1" -d "$out" android/bridge/DeviceControl.java bench/DeviceControlTest.java
java -cp "$1:$out" app.vivy.android.DeviceControlTest
javac -cp "$1" -d "$out" android/bridge/PublicSource.java bench/PublicSourceTest.java
java -cp "$1:$out" app.vivy.android.PublicSourceTest
javac -cp "$1:$out" -d "$out" android/environment/DeliveredDocument.java bench/DeliveredDocumentTest.java
java -cp "$1:$out" app.vivy.android.DeliveredDocumentTest
javac -cp "$1:$out" -d "$out" android/kernel/GitDraft.java bench/GitDraftTest.java
java -cp "$1:$out" app.vivy.android.GitDraftTest
javac -cp "$1:$out" -d "$out" android/kernel/InstallScope.java bench/InstallScopeTest.java
java -cp "$1:$out" app.vivy.android.InstallScopeTest
javac -cp "$1:$out" -d "$out" android/compiler/AppIdentity.java android/mobile/ProjectInstall.java bench/ProjectInstallTest.java
java -cp "$1:$out" app.vivy.android.ProjectInstallTest
javac -cp "$1:$out" -d "$out" android/kernel/WorkspaceTransfer.java bench/WorkspaceTransferTest.java
java -cp "$1:$out" app.vivy.android.WorkspaceTransferTest
javac -cp "$1:$out" -d "$out" android/kernel/ContextBudget.java bench/ContextBudgetTest.java
java -cp "$1:$out" app.vivy.android.ContextBudgetTest
javac -cp "$1" -d "$out" android/compiler/SkillAssembly.java android/kernel/SourceTree.java bench/CheckoutTest.java
mkdir "$out/tree"
java -cp "$1:$out" app.vivy.android.CheckoutTest "$out/tree"
javac -cp "$1:$out" -d "$out" android/kernel/ChatSource.java bench/ChatSourceTest.java
java -cp "$1:$out" app.vivy.android.ChatSourceTest
javac -cp "$1:$out" -d "$out" android/kernel/SkillScope.java android/kernel/CoreCatalog.java bench/CompositionTest.java
java -cp "$1:$out" app.vivy.android.CompositionTest
javac -cp "$1:$out" -d "$out" application/skills/vivy_core/skills/interaction_design/native/InteractionCheck.java android/kernel/RoomComparison.java bench/InteractionCheckTest.java
java -cp "$1:$out" app.vivy.android.InteractionCheckTest
javac -cp "$1:$out" -d "$out" android/quality/QualityPlan.java bench/DispatchTest.java
java -cp "$1:$out" app.vivy.android.DispatchTest
javac -cp "$1:$out" -d "$out" android/kernel/ConnectionBook.java android/kernel/ConnectionRecord.java bench/ConnectionBookTest.java
java -cp "$1:$out" app.vivy.android.ConnectionBookTest
bash bench/folder-recovery.sh "$1"
javac -cp "$1:$out" -d "$out" android/kernel/RoutingReview.java bench/RoutingReviewTest.java android/kernel/RoutingTrial.java bench/RoutingTrialTest.java android/environment/ProjectInspection.java android/kernel/ResearchRoute.java android/kernel/ResearchTrial.java bench/ResearchRouteTest.java bench/RouteEvaluation.java bench/RouteEvaluationTest.java bench/RouteReplay.java bench/ManualRoute.java bench/ManualRouteTest.java bench/RouteProbe.java
java -cp "$1:$out" app.vivy.android.RoutingReviewTest
java -cp "$1:$out" app.vivy.android.RoutingTrialTest
sed -n '/^    if(old!=null && old.state.matches/,/^    \/\/ An accepted tool call/p' android/kernel/BackgroundWork.java > "$out/target.inc"
sed "/INSERT_PREFLIGHT/r $out/target.inc" bench/RoomTargetTest.java.in > "$out/RoomTargetTest.java"
javac -cp "$1:$out" -d "$out" android/kernel/ChatOrigin.java "$out/RoomTargetTest.java"
java -cp "$1:$out" app.vivy.android.RoomTargetTest
java -cp "$1:$out" app.vivy.android.ResearchRouteTest
java -cp "$1:$out" app.vivy.android.RouteEvaluationTest
java -cp "$1:$out" app.vivy.android.RouteReplay bench/route-observations.txt
java -cp "$1:$out" app.vivy.android.ManualRoute bench/route-observations.txt --initialize --enable
java -cp "$1:$out" app.vivy.android.ManualRouteTest
java -cp "$1:$out" app.vivy.android.RouteProbe
if [[ -n "${VIVY_LOCAL_ROUTE_MODEL:-}" ]]; then
  CLASSPATH="$1:$out" python3 -B bench/route_probe.py "$VIVY_LOCAL_ROUTE_MODEL"
fi
javac -cp "$1:$out" -d "$out" android/environment/SourceReference.java android/skills/RuntimePackages.java android/skills/icons/SkillPng.java android/skills/SkillImport.java android/skills/SkillRepository.java android/skills/SkillDocument.java android/recovery/InstalledModules.java bench/SkillImportTest.java
java -cp "$1:$out" app.vivy.android.SkillImportTest
javac -cp "$1:$out" -d "$out" android/quality/ArchitectureContract.java android/environment/SkillMounts.java bench/SkillTreeTest.java
java -cp "$1:$out" app.vivy.android.SkillTreeTest
# LocalHistory's desktop constructor uses real Git, without an Android runtime.
printf '%s\n' 'package android.content; public abstract class Context { public abstract java.io.File getNoBackupFilesDir(); public abstract Info getApplicationInfo(); public static class Info { public String nativeLibraryDir; } }' > "$out/Context.java"
javac -cp "$1:$out" -d "$out" "$out/Context.java" android/environment/ThreeWay.java android/environment/LocalHistory.java bench/SkillReleaseTest.java
java -cp "$1:$out" app.vivy.android.SkillReleaseTest "$(command -v git)" "$out" "${@:2}"
javac -d "$out" android/mobile/BuildArtifacts.java android/compiler/CheckedBuild.java android/compiler/DexReuse.java bench/BuildArtifactsTest.java bench/DiskReuseTest.java
java -cp "$out" app.vivy.android.DiskReuseTest
java -cp "$out" app.vivy.android.BuildArtifactsTest
javac -cp "$1" -d "$out" android/compiler/MavenGraph.java android/compiler/ProjectLibraries.java bench/ProjectLibrariesTest.java
java -cp "$1:$out" app.vivy.android.ProjectLibrariesTest "$out/locks"
javac -d "$out" android/features/AnswerBlocks.java bench/AnswerBlocksTest.java
java -cp "$out" app.vivy.android.AnswerBlocksTest
javac -d "$out" android/compiler/RuntimeCache.java bench/RuntimeCacheTest.java
java -cp "$out" app.vivy.android.RuntimeCacheTest
javac -d "$out" android/kernel/CheckpointHome.java bench/CheckpointHomeTest.java
java -cp "$out" app.vivy.android.CheckpointHomeTest "$out"

javac -d "$out" android/kernel/StreamPreview.java bench/StreamPreviewTest.java
java -cp "$out" app.vivy.android.StreamPreviewTest
javac -cp "$1" -d "$out" android/environment/PreviewResult.java bench/PreviewResultTest.java
java -cp "$1:$out" app.vivy.android.PreviewResultTest
javac -cp "$1" -d "$out" android/kernel/RoomEvidence.java bench/RoomEvidenceTest.java
java -cp "$1:$out" app.vivy.android.RoomEvidenceTest

# Run the production coverage logic without booting the Android execution backends.
{
  echo 'package app.vivy.android; import org.json.*; import java.util.*; import java.nio.charset.StandardCharsets; final class TrialEvidence {'
  sed -n '/^  final JSONArray results/,/^  static void validate/{ /^  static void validate/!p; }' android/quality/TrialEvidence.java
  sed -n '/^  void missing(/,/^  private String invoke/{ /^  private String invoke/!p; }' android/quality/TrialEvidence.java
  sed -n '/^  static String identity(/,$p' android/quality/TrialEvidence.java
} > "$out/TrialEvidence.java"
javac -cp "$1:$out" -d "$out" "$out/TrialEvidence.java" bench/TrialOutcomeTest.java
java -cp "$1:$out" app.vivy.android.TrialOutcomeTest
