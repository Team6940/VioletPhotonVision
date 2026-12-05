<script setup lang="ts">
import { useSettingsStore } from "@/stores/settings/GeneralSettingsStore";
import { useStateStore } from "@/stores/StateStore";
import type { StreamPreviewSettings } from "@/types/SettingTypes";
import { computed, ref } from "vue";

const tempSettings = ref<StreamPreviewSettings>({ ...useSettingsStore().streamPreview });

const resetTempSettings = () => {
  tempSettings.value = { ...useSettingsStore().streamPreview };
};

const dirty = computed(() => JSON.stringify(tempSettings.value) !== JSON.stringify(useSettingsStore().streamPreview));

const save = async () => {
  try {
    const response = await useSettingsStore().updateStreamPreviewSettings({ ...tempSettings.value });
    useStateStore().showSnackbarMessage({
      message: response.data.text || response.data,
      color: "success"
    });
  } catch (error) {
    resetTempSettings();
    // eslint-disable-next-line @typescript-eslint/no-explicit-any
    const err = error as any;
    if (err.response) {
      useStateStore().showSnackbarMessage({
        color: "error",
        message: err.response.data.text || err.response.data
      });
    } else {
      useStateStore().showSnackbarMessage({
        color: "error",
        message: "Could not save preview streaming settings"
      });
    }
  }
};
</script>

<template>
  <pv-card class="mb-3">
    <div class="pb-2 text-base font-semibold">Webpage Preview Streaming</div>
    <div class="text-pv-on-background/60 pb-3 text-sm">
      Size and rate of the camera streams shown in this browser. Lowering these reduces load on the coprocessor without
      affecting detection.
    </div>

    <div class="pt-1">
      <pv-switch
        v-model="tempSettings.followInputResolution"
        label="Keep Up with Raw Settings"
        tooltip="Stream the preview at the camera's configured input resolution and frame rate instead of the values below"
        :switch-cols="8"
      />

      <pv-slider
        v-model="tempSettings.width"
        label="Width"
        :min="16"
        :max="2560"
        :step="2"
        :disabled="tempSettings.followInputResolution"
        :slider-cols="8"
      />
      <pv-slider
        v-model="tempSettings.height"
        label="Height"
        :min="16"
        :max="1440"
        :step="2"
        :disabled="tempSettings.followInputResolution"
        :slider-cols="8"
      />
      <pv-slider
        v-model="tempSettings.fps"
        label="Rate (FPS)"
        tooltip="0 means unlimited"
        :min="0"
        :max="120"
        :disabled="tempSettings.followInputResolution"
        :slider-cols="8"
      />

      <div class="mt-4 flex justify-end gap-2">
        <pv-button variant="text" :disabled="!dirty" @click="resetTempSettings">Reset</pv-button>
        <pv-button variant="primary" :disabled="!dirty" @click="save">Save</pv-button>
      </div>
    </div>
  </pv-card>
</template>
