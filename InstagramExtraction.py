
import instaloader
from urllib.parse import urlparse
from functools import lru_cache


@lru_cache(maxsize=1)
def load_instagram():

    # Create the Instagram loader
    loader = instaloader.Instaloader()

    return loader


class InstagramExtraction:

    # Extract the shortcode from an Instagram URL
    def extract_shortcode(self, url):

        # Break down the URL into its individual parts
        parsed_url = urlparse(url)
        path = parsed_url.path.strip("/").split("/")

        # Check if the URL belongs to Instagram
        if parsed_url.hostname not in (
            "instagram.com",
            "www.instagram.com"
        ):
            raise ValueError("Invalid Instagram URL")

        # Check if the URL contains a valid post type
        if len(path) < 2 or path[0] not in ("p", "reel", "tv"):
            raise ValueError("Invalid Instagram post URL")

        return path[1]

    # Extract the caption from an Instagram post
    def extract_caption(self, url):

        # Get the shortcode of the Instagram post
        shortcode = self.extract_shortcode(url)

        # Load the Instagram post using its shortcode
        post = instaloader.Post.from_shortcode(
            self.loader.context,
            shortcode
        )

        # Return the caption of the Instagram post
        return post.caption or ""

    def __init__(self, url):

        self.url = url

        # Load the Instagram loader
        self.loader = load_instagram()

        # Extract the caption from the provided URL
        self.caption = self.extract_caption(self.url)
