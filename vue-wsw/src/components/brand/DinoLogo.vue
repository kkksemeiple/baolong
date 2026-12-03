<script setup lang="ts">
/**
 * 暴龙小图标（静态）
 * 用户提供的「暴龙图标」素材。
 * 结构：正方形底 + 恐龙图案贴底放置，再统一裁切圆角；不使用居中布局。
 */
import dinoHead from '@/assets/brand/dino-head.png'

withDefaults(defineProps<{ size?: number }>(), { size: 32 })
</script>

<template>
  <span
    class="dino-logo"
    :style="{
      width: `${size}px`,
      height: `${size}px`,
      borderRadius: `${Math.round(size * 0.24)}px`,
    }"
  >
    <img :src="dinoHead" alt="暴龙万事屋" class="dino-logo__img" />
  </span>
</template>

<style scoped>
.dino-logo {
  display: flex;
  flex-shrink: 0;
  align-items: flex-end;
  justify-content: center;
  overflow: hidden;
  background: var(--wsw-deep);
}

.dino-logo__img {
  display: block;
  width: 100%;
  height: auto;
}
</style>
