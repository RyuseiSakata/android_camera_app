#!/usr/bin/env python3
"""
Twitch Clipper Notebook Merger
Merges all notebook parts into a complete Jupyter notebook
"""

import json
import os

def merge_notebook_parts():
    """Merge all notebook parts into a complete notebook"""
    
    # Define the parts to merge
    parts = [
        "twitch_clipper_part1.ipynb",
        "twitch_clipper_part2.ipynb", 
        "twitch_clipper_part3.ipynb",
        "twitch_clipper_part4.ipynb",
        "twitch_clipper_part5.ipynb"
    ]
    
    # Initialize the complete notebook
    complete_notebook = {
        "cells": [],
        "metadata": {
            "kernelspec": {
                "display_name": "Python 3",
                "language": "python",
                "name": "python3"
            },
            "language_info": {
                "codemirror_mode": {
                    "name": "ipython",
                    "version": 3
                },
                "file_extension": ".py",
                "mimetype": "text/x-python",
                "name": "python",
                "nbconvert_exporter": "python",
                "pygments_lexer": "ipython3",
                "version": "3.8.5"
            }
        },
        "nbformat": 4,
        "nbformat_minor": 4
    }
    
    # Merge all parts
    for part_file in parts:
        if os.path.exists(part_file):
            print(f"📄 Reading {part_file}...")
            with open(part_file, 'r', encoding='utf-8') as f:
                part_data = json.load(f)
                complete_notebook["cells"].extend(part_data["cells"])
        else:
            print(f"⚠️  {part_file} not found, skipping...")
    
    # Write the complete notebook
    output_file = "twitch_clipper_complete.ipynb"
    with open(output_file, 'w', encoding='utf-8') as f:
        json.dump(complete_notebook, f, indent=2, ensure_ascii=False)
    
    print(f"✅ Complete notebook saved as: {output_file}")
    print(f"📊 Total cells: {len(complete_notebook['cells'])}")
    
    return output_file

if __name__ == "__main__":
    merge_notebook_parts() 