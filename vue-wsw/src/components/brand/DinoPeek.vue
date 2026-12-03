<script setup lang="ts">
/**
 * 登录页「探头」恐龙插画
 * 使用用户提供的「登录左侧页暴龙素材」。
 * 动画：身体轻微上下浮动；叠放一张闭眼帧实现眨眼。
 */
import dinoPeek from '@/assets/brand/dino-peek.png'
import dinoPeekBlink from '@/assets/brand/dino-peek-blink.png'
</script>

<template>
  <div class="dino-peek">
    <div class="dino-peek__frame">
      <img :src="dinoPeek" alt="暴龙万事屋吉祥物" class="dino-peek__img" />
      <img :src="dinoPeekBlink" alt="" aria-hidden="true" class="dino-peek__img dino-peek__img--blink" />
    </div>
  </div>
</template>

<style scoped>
.dino-peek {
  position: relative;
  width: 100%;
  height: 100%;
  overflow: visible;
}

.dino-peek__frame {
  position: absolute;
  left: 0;
  bottom: 0;
  width: 100%;
  aspect-ratio: 954 / 878;
  transform-origin: 50% 100%;
  animation: dino-bob 4.2s ease-in-out infinite;
}

.dino-peek__img {
  position: absolute;
  inset: 0;
  display: block;
  width: 100%;
  height: 100%;
  object-fit: contain;
}

/* 闭眼帧只在眨眼瞬间显示 */
.dino-peek__img--blink {
  opacity: 0;
  animation: dino-blink 5.2s infinite;
}

@keyframes dino-bob {
  0%,
  100% {
    transform: translateY(0) rotate(-0.8deg);
  }
  50% {
    transform: translateY(-5px) rotate(0.8deg);
  }
}

@keyframes dino-blink {
  0%,
  93%,
  97%,
  100% {
    opacity: 0;
  }
  94%,
  96% {
    opacity: 1;
  }
}
</style>
