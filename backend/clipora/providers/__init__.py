from .base import (AmbiguousSubmitError, Capabilities, ImageInput, PermanentProviderError, ProviderError,
                   ReferenceInput, TaskState, TransientProviderError, VideoProvider)


def build_provider(settings) -> VideoProvider:
    if settings.provider == "runway":
        from .runway import RunwayProvider

        return RunwayProvider(
            api_secret=settings.runway_api_secret, base_url=settings.runway_api_base,
            api_version=settings.runway_api_version, video_model=settings.runway_video_model,
            image_model=settings.runway_image_model, tts_model=settings.runway_tts_model,
        )
    from .demo import DemoProvider

    return DemoProvider(spool_dir=settings.db_path.parent / "demo_spool", fonts_dir=settings.assets_dir / "fonts")


__all__ = ["build_provider", "VideoProvider", "Capabilities", "TaskState", "ImageInput", "ReferenceInput",
           "ProviderError", "TransientProviderError", "PermanentProviderError", "AmbiguousSubmitError"]
