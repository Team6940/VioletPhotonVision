<script setup lang="ts">
import { CheckboxIndicator, CheckboxRoot } from "reka-ui";
import IconCheck from "~icons/mdi/check";

const value = defineModel<boolean>();

withDefaults(defineProps<{ disabled?: boolean; label?: string; id?: string }>(), {
  disabled: false
});
</script>

<template>
  <checkbox-root
    :id="id"
    v-model="value"
    :disabled="disabled"
    :aria-label="label"
    class="border-pv-on-background/25 data-[state=checked]:border-pv-primary data-[state=checked]:bg-pv-primary/20 focus-visible:ring-pv-primary inline-flex size-5 shrink-0 cursor-pointer items-center justify-center rounded border bg-black/20 text-(--pv-primary) transition outline-none focus-visible:ring-2 focus-visible:ring-offset-1 focus-visible:ring-offset-black/20 disabled:cursor-not-allowed disabled:opacity-40"
  >
    <checkbox-indicator>
      <icon-check class="size-4" />
    </checkbox-indicator>
  </checkbox-root>
</template>
