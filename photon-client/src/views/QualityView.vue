<script setup lang="ts">
import DetectionStabilityCard from "@/components/quality/DetectionStabilityCard.vue";
import PhotonCameraStream from "@/components/app/photon-camera-stream.vue";
import { useCameraSettingsStore } from "@/stores/settings/CameraSettingsStore";
import { useStateStore } from "@/stores/StateStore";
import { computed } from "vue";

// Same streams the dashboard shows, so the tag you are measuring stays visible while tuning.
const showStreams = computed<number[]>(() => {
  const ret: number[] = [];
  if (useCameraSettingsStore().currentPipelineSettings.inputShouldShow) ret.push(0);
  if (useCameraSettingsStore().currentPipelineSettings.outputShouldShow) ret.push(1);
  return ret.length === 0 ? [1] : ret;
});
</script>

<template>
  <div class="p-3">
    <pv-alert
      v-if="!useStateStore().backendConnected"
      class="mb-3"
      color="warning"
      variant="tonal"
      text="Not connected to the backend. Measurements require a live camera feed."
    />

    <pv-card class="mb-3">
      <div class="pb-2 text-lg font-semibold">Preview</div>
      <hr class="w-full border-t border-white/10" />
      <div class="stream-viewer-container flex flex-1 flex-wrap items-center justify-between gap-2 p-2">
        <div v-if="showStreams.includes(0)" class="stream-view flex h-full flex-1 items-center justify-center">
          <photon-camera-stream
            id="quality-input-camera-stream"
            :camera-settings="useCameraSettingsStore().currentCameraSettings"
            stream-type="Raw"
            style="width: 100%; height: auto; max-height: 100%"
          />
        </div>
        <div v-if="showStreams.includes(1)" class="stream-view flex h-full flex-1 items-center justify-center">
          <photon-camera-stream
            id="quality-output-camera-stream"
            :camera-settings="useCameraSettingsStore().currentCameraSettings"
            stream-type="Processed"
            style="width: 100%; height: auto; max-height: 100%"
          />
        </div>
      </div>
    </pv-card>

    <DetectionStabilityCard />
  </div>
</template>

<style scoped>
.stream-viewer-container {
  display: flex;
  justify-content: center;
}
.stream-view {
  max-width: 500px;
}
@media only screen and (max-width: 512px) {
  .stream-view {
    min-width: 80%;
  }
}
</style>
